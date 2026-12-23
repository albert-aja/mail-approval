package app.approval.request;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.Instant;

@Data
@TableName("request")
public class Request {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long typeId;
    private String title;
    private String details;
    private BigDecimal amount;
    private String currency;
    private Long requesterId;
    private Long applicationId;
    private String appReference;
    private RequestState state;
    private String contentHash;
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;
    private Instant updatedAt;

    public String number() {
        return "REQ-" + id;
    }
}
