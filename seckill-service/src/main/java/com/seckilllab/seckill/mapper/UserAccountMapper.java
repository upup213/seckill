package com.seckilllab.seckill.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.seckilllab.seckill.entity.UserAccount;
import org.apache.ibatis.annotations.Mapper;

/**
 * 用户账户 Mapper。
 */
@Mapper
public interface UserAccountMapper extends BaseMapper<UserAccount> {
}
