package app.approval.mail;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.*;

import java.time.Instant;

public interface OutboxMapper extends BaseMapper<OutboxMail> {

    @Select("""
            update approval.outbox set state = 'SENDING', attempts = attempts + 1, lease_until = #{until}
             where id = (select id from approval.outbox where state = 'PENDING' and next_attempt_at <= #{now}
                          order by id limit 1 for update skip locked)
            returning *""")
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    OutboxMail claim(@Param("now") Instant now, @Param("until") Instant until);

    /** A crash while sending: send again, unless that has already happened too often. */
    @Update("""
            update approval.outbox set state = case when attempts >= #{max} then 'FAILED' else 'PENDING' end, lease_until = null
             where state = 'SENDING' and lease_until < #{now}""")
    void recover(@Param("now") Instant now, @Param("max") int max);

    @Update("update approval.outbox set state = 'SENT', body_text = null, body_html = null, lease_until = null where id = #{id}")
    void sent(long id);

    @Update("update approval.outbox set state = #{state}, next_attempt_at = #{next}, lease_until = null where id = #{id}")
    void failed(@Param("id") long id, @Param("state") String state, @Param("next") Instant next);

    @Update("update approval.outbox set state = 'PENDING', attempts = 0, next_attempt_at = #{now} where id = #{id} and state = 'FAILED'")
    int retry(@Param("id") long id, @Param("now") Instant now);
}
