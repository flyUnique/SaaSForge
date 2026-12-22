package io.saasforge.iam.adapter.persistence.mybatis.user;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.port.IamUserAccountConflictException;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.IamUserSearchPage;
import org.springframework.dao.DuplicateKeyException;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public class MybatisPlusIamUserRepository implements IamUserRepository {

    private final IamUserMapper mapper;
    private final IamUserEntityConverter converter;

    public MybatisPlusIamUserRepository(IamUserMapper mapper) {
        this(mapper, new IamUserEntityConverter());
    }

    public MybatisPlusIamUserRepository(IamUserMapper mapper, IamUserEntityConverter converter) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void insert(IamUser user) {
        try {
            mapper.insert(converter.toEntity(user));
        } catch (DuplicateKeyException exception) {
            throw new IamUserAccountConflictException(exception);
        }
    }

    @Override
    public boolean update(IamUser user, long expectedVersion) {
        Objects.requireNonNull(user, "user");
        if (expectedVersion < 0) {
            throw new IllegalArgumentException("expectedVersion must not be negative");
        }
        if (user.versionNo() == expectedVersion) {
            return mapper.countCurrentVersion(user.userId(), expectedVersion) == 1;
        }
        if (expectedVersion == Long.MAX_VALUE || user.versionNo() != expectedVersion + 1) {
            throw new IllegalArgumentException("User update must advance exactly one version");
        }
        try {
            return mapper.updateUser(converter.toEntity(user), expectedVersion) == 1;
        } catch (DuplicateKeyException exception) {
            throw new IamUserAccountConflictException(exception);
        }
    }

    @Override
    public Optional<IamUser> findById(Long userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(mapper.selectById(userId)).map(converter::toDomain);
    }

    @Override
    public Optional<IamUser> findByAccount(String account) {
        if (account == null || account.isBlank()) {
            return Optional.empty();
        }
        LambdaQueryWrapper<IamUserEntity> query = Wrappers.lambdaQuery(IamUserEntity.class)
                .and(accountQuery -> accountQuery
                        .eq(IamUserEntity::getUsername, account)
                        .or()
                        .eq(IamUserEntity::getMobile, account)
                        .or()
                        .eq(IamUserEntity::getEmail, account));
        return Optional.ofNullable(mapper.selectOne(query)).map(converter::toDomain);
    }

    @Override
    public IamUserSearchPage pageActive(String keyword, long offset, int limit) {
        if (limit <= 0 || offset < 0) {
            return new IamUserSearchPage(List.of(), 0);
        }
        long total = mapper.selectCount(activeKeywordQuery(keyword));
        if (total == 0 || offset >= total) {
            return new IamUserSearchPage(List.of(), total);
        }
        LambdaQueryWrapper<IamUserEntity> query = activeKeywordQuery(keyword)
                .orderByAsc(IamUserEntity::getUsername)
                .last("limit " + limit + " offset " + offset);
        return new IamUserSearchPage(
                mapper.selectList(query).stream().map(converter::toDomain).toList(),
                total
        );
    }

    private static LambdaQueryWrapper<IamUserEntity> activeKeywordQuery(String keyword) {
        String trimmed = keyword == null ? "" : keyword.trim();
        LambdaQueryWrapper<IamUserEntity> query = Wrappers.lambdaQuery(IamUserEntity.class)
                .eq(IamUserEntity::getStatus, IamUserStatus.ACTIVE.name());
        if (!trimmed.isEmpty()) {
            String pattern = "%" + escapeLike(trimmed) + "%";
            query.and(keywordQuery -> keywordQuery
                    .apply("username ilike {0} escape {1}", pattern, "\\")
                    .or()
                    .apply("display_name ilike {0} escape {1}", pattern, "\\"));
        }
        return query;
    }

    private static String escapeLike(String keyword) {
        return keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
