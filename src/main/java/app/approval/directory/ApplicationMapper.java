package app.approval.directory;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface ApplicationMapper extends BaseMapper<Application> {

    @Insert("insert into approval.application_type (application_id, type_id) values (#{applicationId}, #{typeId}) on conflict do nothing")
    void allow(@Param("applicationId") long applicationId, @Param("typeId") long typeId);

    @Select("select count(*) from approval.application_type where application_id = #{applicationId} and type_id = #{typeId}")
    int allowed(@Param("applicationId") long applicationId, @Param("typeId") long typeId);
}
