package app.approval.request;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.Instant;

@Data
@TableName("step_approver")
public class StepApprover {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long stepId;
    private Long userId;
    private String referenceHash;
    private Boolean decided;
}
