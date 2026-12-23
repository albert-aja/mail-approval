package app.approval.directory;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Select;

public interface RequestTypeMapper extends BaseMapper<RequestType> {

    @Select("select id from approval.request_type where id = #{id} for update")
    Long lock(long id);
}
