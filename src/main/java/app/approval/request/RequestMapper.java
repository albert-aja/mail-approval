package app.approval.request;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Select;

public interface RequestMapper extends BaseMapper<Request> {

    /** Serialises every change to one request; flushing the cache makes later reads see committed rows. */
    @Select("select * from approval.request where id = #{id} for update")
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    Request lock(long id);
}
