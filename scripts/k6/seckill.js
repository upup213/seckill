// 秒杀提交链路 k6 脚本。
//
// 单机运行：k6 run scripts/k6/seckill.js
// 指定地址：k6 run -e BASE_URL=http://127.0.0.1:8080 -e ADMIN_TOKEN=test-admin-token -e ACTIVITY_ID=1 scripts/k6/seckill.js
//
// 多台压测机并行：
//   1) 先在一台机器（或手工 curl）执行 reset / experiment / preheat；
//   2) 每台 worker 用 SKIP_SETUP=1 跳过重置，只保留对账闸门；
//   3) 用 INSTANCE_ID / INSTANCE_COUNT 划分用户区间，避免多机抢同一批用户；
//   4) 用 --execution-segment 切分同一条 ramping 曲线。
//
// 示例（共 4 台，第 2 台）：
//   k6 run --execution-segment 2/4 \
//     -e INSTANCE_ID=2 -e INSTANCE_COUNT=4 -e SKIP_SETUP=1 \
//     -e BASE_URL=http://<应用机内网IP>:8080 -e ADMIN_TOKEN=<token> \
//     scripts/k6/seckill.js
//
// 下面的 thresholds 仍需按实测数据校准。

import http from 'k6/http';
import { check, sleep } from 'k6';

const INSTANCE_ID = Number(__ENV.INSTANCE_ID || 0);
const INSTANCE_COUNT = Math.max(1, Number(__ENV.INSTANCE_COUNT || 1));
const SKIP_SETUP = __ENV.SKIP_SETUP === '1';
const USER_ID_BASE = Number(__ENV.USER_ID_BASE || 1003);
const USER_COUNT = Number(__ENV.USER_COUNT || 1000);
// 压测分组：G1 sync+precheck / G2 sync 无 precheck / G3 async+precheck / G4 async+故障
const MODE = (__ENV.MODE || 'async').toLowerCase();
const PRECHECK = (__ENV.PRECHECK || 'true').toLowerCase() === 'true';
// 关单延迟必须大于压测时长，否则库存在压测中被关单回补，导致累计单量大于库存、sold 归零
const CLOSE_DELAY = __ENV.CLOSE_DELAY || '15m';
// 默认不轮询：压测关心提交吞吐，轮询会占满 VU 并产生大量 404
const POLL_TIMES = Number(__ENV.POLL_TIMES || 0);

export const options = {
  scenarios: {
    seckill_write: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: [
        { duration: '30s', target: 500 },
        { duration: '30s', target: 1000 },
        { duration: '30s', target: 2000 },
        { duration: '10s', target: 0 },
      ],
    },
  },
  thresholds: {
    // 只对提交接口判定；轮询在售罄后返回 404 属预期，不参与失败率
    'http_req_failed{name:seckill_submit}': ['rate<0.01'],
    'http_req_duration{name:seckill_submit}': ['p(95)<300', 'p(99)<500'],
  },
};

function jsonCode(response) {
  try {
    const body = JSON.parse(response.body);
    return body ? body.code : undefined;
  } catch (e) {
    return undefined;
  }
}

function adminHeaders(adminToken) {
  return {
    'Content-Type': 'application/json',
    'X-Admin-Token': adminToken,
  };
}

export function setup() {
  const baseUrl = (__ENV.BASE_URL || 'http://127.0.0.1:8080').replace(/\/$/, '');
  const adminToken = __ENV.ADMIN_TOKEN || 'test-admin-token';
  const activityId = Number(__ENV.ACTIVITY_ID || 1);

  const headers = adminHeaders(adminToken);

  // 多机压测时只有一台执行重置，其余实例跳过，否则会清掉别人正在跑的数据
  if (!SKIP_SETUP) {
    // 等上一轮的异步消息消费完，避免 reset 与在途建单并发产生脏数据
    sleep(3);

    // 1. 重置测试数据
    const resetRes = http.post(`${baseUrl}/api/admin/experiment/reset`, null, {
      headers,
      tags: { name: 'admin_reset' },
    });
    check(resetRes, {
      'reset: HTTP 200': (r) => r.status === 200,
      'reset: JSON code present': (r) => jsonCode(r) !== undefined,
    });

    // 2. 切换落单模式与预扣开关，关单延迟固定为大于压测时长的值
    const experimentRes = http.post(
      `${baseUrl}/api/admin/experiment`,
      JSON.stringify({ mode: MODE, precheckEnabled: PRECHECK, closeDelay: CLOSE_DELAY }),
      { headers, tags: { name: 'admin_experiment' } },
    );
    check(experimentRes, {
      'experiment: HTTP 200': (r) => r.status === 200,
      'experiment: JSON code present': (r) => jsonCode(r) !== undefined,
    });

    // 3. 活动与库存预热
    const preheatRes = http.post(`${baseUrl}/api/admin/activity/${activityId}/preheat`, null, {
      headers,
      tags: { name: 'admin_preheat' },
    });
    check(preheatRes, {
      'preheat: HTTP 200': (r) => r.status === 200,
      'preheat: JSON code present': (r) => jsonCode(r) !== undefined,
    });
  }

  // 4. 对账闸门：四方口径一致且无在途请求才允许开始压测（所有实例都校验）
  const reconcileRes = http.get(
    `${baseUrl}/api/admin/reconcile?activityId=${activityId}`,
    { headers, tags: { name: 'admin_reconcile' } },
  );
  let ready = false;
  try {
    const body = JSON.parse(reconcileRes.body);
    ready = body && body.data && body.data.readyForStress === true;
  } catch (e) {
    ready = false;
  }
  check(reconcileRes, {
    'reconcile: HTTP 200': (r) => r.status === 200,
    'reconcile: readyForStress=true': () => ready,
  });
  if (!ready) {
    throw new Error(`对账未通过，禁止开始压测: ${reconcileRes.body}`);
  }

  return {
    baseUrl,
    adminToken,
    activityId,
    instanceId: INSTANCE_ID,
    instanceCount: INSTANCE_COUNT,
    userIdBase: USER_ID_BASE,
    userCount: USER_COUNT,
  };
}

export default function (data) {
  // 多机场景：每台机器负责一段用户区间，避免不同机器抢同一个用户的限购额度
  const perInstance = Math.max(1, Math.floor(data.userCount / data.instanceCount));
  const instanceOffset = data.instanceId * perInstance;
  // 按迭代轮换用户，避免少量 VU 反复消耗同一个用户的限购额度
  const userIndex = (__VU * 7 + __ITER * 13) % perInstance;
  const userId = data.userIdBase + instanceOffset + userIndex;
  const requestId = `vu-${data.instanceId}-${userId}-${__VU}-${__ITER}-${Date.now()}`;
  const payload = JSON.stringify({ activityId: data.activityId, quantity: 1 });
  const headers = {
    'Content-Type': 'application/json',
    'X-User-Id': String(userId),
    'X-Request-Id': requestId,
  };

  const res = http.post(`${data.baseUrl}/api/seckill/orders`, payload, {
    headers,
    tags: { name: 'seckill_submit' },
  });
  check(res, {
    'submit: HTTP 200/202': (r) => r.status === 200 || r.status === 202,
    'submit: JSON code present': (r) => jsonCode(r) !== undefined,
  });

  if (POLL_TIMES > 0) {
    pollRequest(data, requestId, userId);
  }
}

// 轮询异步结果；sync 模式下直接返回订单号，这里仍按请求状态查询
export function pollRequest(data, requestId, userId) {
  const headers = { 'X-User-Id': String(userId) };

  for (let i = 0; i < 5; i++) {
    const res = http.get(`${data.baseUrl}/api/seckill/requests/${requestId}`, {
      headers,
      tags: { name: 'seckill_poll' },
    });
    // 骨架阶段请求未落库返回 404；未初始化用户返回 403，均属于当前预期
    check(res, {
      'poll: HTTP 200/403/404': (r) => r.status === 200 || r.status === 403 || r.status === 404,
      'poll: JSON code present when 200': (r) => r.status !== 200 || jsonCode(r) !== undefined,
    });
    sleep(0.2);
  }
}
