package com.seckilllab.seckill.service;

import com.seckilllab.common.exception.BizException;
import com.seckilllab.common.result.ErrorCode;
import com.seckilllab.common.web.UserValidator;
import com.seckilllab.seckill.entity.UserAccount;
import com.seckilllab.seckill.mapper.UserAccountMapper;
import org.springframework.stereotype.Service;

/**
 * 基于用户账户表的身份校验实现。
 */
@Service
public class UserAccountValidator implements UserValidator {

    private final UserAccountMapper userAccountMapper;

    public UserAccountValidator(UserAccountMapper userAccountMapper) {
        this.userAccountMapper = userAccountMapper;
    }

    @Override
    public void validate(long userId) {
        UserAccount account = userAccountMapper.selectById(userId);
        if (account == null || account.getStatus() == null || account.getStatus() != 0) {
            throw new BizException(ErrorCode.FORBIDDEN, "用户不存在或已被禁用");
        }
    }
}
