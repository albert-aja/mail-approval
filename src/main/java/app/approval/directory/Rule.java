package app.approval.directory;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;

@Data
@TableName("rule")
public class Rule {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long typeId;
    private String currency;
    private BigDecimal minAmount;
    private BigDecimal maxAmount;
    private Boolean active;
}
