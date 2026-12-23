package app.approval.request;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.Instant;

@Data
@TableName("step")
public class Step {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long requestId;
    private Integer level;
    private StepState state;
}
