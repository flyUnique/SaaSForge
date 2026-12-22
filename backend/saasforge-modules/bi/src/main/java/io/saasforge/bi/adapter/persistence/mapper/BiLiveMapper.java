package io.saasforge.bi.adapter.persistence.mapper;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.exceptions.TooManyResultsException;

import java.util.List;

/** Native reads that must observe JDBC rather than the MyBatis session cache. */
public interface BiLiveMapper<T> extends BaseMapper<T> {
    List<T> selectLiveList(Wrapper<T> query);

    default T selectLiveOne(Wrapper<T> query) {
        List<T> rows = selectLiveList(query);
        if (rows.size() > 1) {
            throw new TooManyResultsException("Expected one result (or null), but found: " + rows.size());
        }
        return rows.isEmpty() ? null : rows.getFirst();
    }

    static <T> T one(BiLiveMapper<T> mapper, Wrapper<T> query) {
        return mapper.selectLiveOne(query);
    }

    static <T> List<T> list(BiLiveMapper<T> mapper, Wrapper<T> query) {
        return mapper.selectLiveList(query);
    }
}
