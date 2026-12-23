package app.mailbridge;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
@MapperScan(value = "app.mailbridge.store", markerInterface = com.baomidou.mybatisplus.core.mapper.BaseMapper.class)
public class MailBridgeApplication {
    public static void main(String[] args) {
        SpringApplication.run(MailBridgeApplication.class, args);
    }
}
