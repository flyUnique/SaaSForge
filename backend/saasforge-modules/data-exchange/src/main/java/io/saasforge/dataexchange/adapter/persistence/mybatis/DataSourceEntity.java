package io.saasforge.dataexchange.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("exchange_data_source")
public class DataSourceEntity extends AbstractScopedResourceEntity {

    @TableField("state_version")
    private long stateVersion;

    @TableField("data_source_code")
    private String dataSourceCode;

    public String getDataSourceCode() {
        return dataSourceCode;
    }

    public void setDataSourceCode(String dataSourceCode) {
        this.dataSourceCode = dataSourceCode;
    }

    public long getStateVersion() {
        return stateVersion;
    }

    public void setStateVersion(long stateVersion) {
        this.stateVersion = stateVersion;
    }
}
