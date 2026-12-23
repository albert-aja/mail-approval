package app.mailbridge.store;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.*;

import java.time.Instant;

public interface MailMessageMapper extends BaseMapper<MailMessage> {

    /** Atomically takes the next due row; SKIP LOCKED keeps concurrent workers off each other's rows. */
    @Select("""
            update mail_message set state = 'SENDING', lease_owner = #{owner}, lease_until = #{until},
                   attempt_count = attempt_count + 1, version = version + 1, updated_at = #{now}
             where id = (select id from mail_message
                          where state = 'RECEIVED' or (state = 'RETRY_PENDING' and next_attempt_at <= #{now})
                          order by id limit 1 for update skip locked)
            returning *
            """)
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    MailMessage claimNext(@Param("owner") String owner, @Param("now") Instant now, @Param("until") Instant until);

    /** Deliberately leaves version alone, so it cannot invalidate a send that is in flight. */
    @Update("""
            update mail_message set label_pending = false, clear_error_label = false
             where id = #{id} and version = #{version}
            """)
    int markLabelled(@Param("id") long id, @Param("version") int version);
}
