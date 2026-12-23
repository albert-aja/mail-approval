package app.approval.directory;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;

@Data
@TableName("application")
public class Application {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String name;
    private String clientId;
    @com.fasterxml.jackson.annotation.JsonIgnore
    private String secretHash;
    private String callbackUrl;
    private Boolean active;
}
