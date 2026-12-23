package app.approval.directory;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface UserMapper extends BaseMapper<User> {

    @Select("""
            select distinct r.id from approval.request r
              join approval.step s on s.request_id = r.id
              join approval.step_approver a on a.step_id = s.id
             where a.user_id = #{userId} and r.state = 'PENDING' and s.state in ('OPEN','WAITING')
             order by r.id""")
    List<Long> requestsWaitingOn(long userId);
}
