package app.approval.directory;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;

@Data
@TableName("request_type")
public class RequestType {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String code;
    private String name;
}
