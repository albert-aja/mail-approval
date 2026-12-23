package app.approval.directory;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;

@Data
@TableName("rule_level")
public class RuleLevel {
    private Long ruleId;
    private Integer level;
    private Long userId;
}
