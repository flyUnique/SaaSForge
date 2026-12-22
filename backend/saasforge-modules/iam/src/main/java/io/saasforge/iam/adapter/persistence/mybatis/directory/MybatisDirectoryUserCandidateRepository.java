package io.saasforge.iam.adapter.persistence.mybatis.directory;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.saasforge.iam.adapter.persistence.mybatis.user.IamUserEntity;
import io.saasforge.iam.adapter.persistence.mybatis.user.IamUserMapper;
import io.saasforge.iam.adapter.persistence.mybatis.user.IamUserEntityConverter;
import io.saasforge.iam.port.IamUserSearchPage;
import io.saasforge.iam.port.directory.DirectoryUserCandidateRepository;
import java.util.Objects;
public final class MybatisDirectoryUserCandidateRepository implements DirectoryUserCandidateRepository {
    private final IamUserMapper users;
    private final IamUserEntityConverter converter = new IamUserEntityConverter();
    public MybatisDirectoryUserCandidateRepository(IamUserMapper users) { this.users = Objects.requireNonNull(users); }
    public IamUserSearchPage pageGlobalActiveInternal(String keyword, long offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 100 || keyword != null && keyword.length() > 100) { throw new IllegalArgumentException("Candidate page bounds"); }
        var query = new QueryWrapper<IamUserEntity>().eq("status", "ACTIVE").eq("user_type", "INTERNAL");
        if (keyword != null && !keyword.isBlank()) {
            query.and(q -> q.like("username", keyword.trim()).or().like("display_name", keyword.trim()));
        }
        long total = users.selectCount(query);
        return new IamUserSearchPage(users.selectList(query.orderByAsc("id").last("LIMIT " + limit + " OFFSET " + offset))
                .stream().map(converter::toDomain).toList(), total);
    }
}
