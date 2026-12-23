package app.approval.inbound;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface InboundMapper extends BaseMapper<Inbound> {

    /** Returns null, without failing the transaction, when the mail is already recorded. */
    @Select("""
            insert into approval.inbound (mailbox, source_id, state) values (#{mailbox}, #{sourceId}, 'RECEIVED')
            on conflict (mailbox, source_id) do nothing returning id""")
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    Long record(@Param("mailbox") String mailbox, @Param("sourceId") String sourceId);
}
