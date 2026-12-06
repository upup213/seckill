package com.seckilllab.common.idempotent;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 幂等记录。
 */
@Data
@TableName("idempotent_record")
public class IdempotentRecord {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private String bizType;

    private String bizNo;

    private String result;

    private LocalDateTime createdAt;
}
