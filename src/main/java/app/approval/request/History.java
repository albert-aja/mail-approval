package app.approval.request;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.Instant;

@Data
@TableName("history")
public class History {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long requestId;
    private String actor;
    private String channel;
    private String event;
    private String remarks;
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant at;
}
