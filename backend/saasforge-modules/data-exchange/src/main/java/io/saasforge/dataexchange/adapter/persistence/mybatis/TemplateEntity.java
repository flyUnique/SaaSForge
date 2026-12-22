package io.saasforge.dataexchange.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("exchange_template")
public class TemplateEntity extends AbstractScopedResourceEntity {

    @TableField("template_code")
    private String templateCode;

    @TableField("direction")
    private String direction;

    public String getTemplateCode() {
        return templateCode;
    }

    public void setTemplateCode(String templateCode) {
        this.templateCode = templateCode;
    }

    public String getDirection() {
        return direction;
    }

    public void setDirection(String direction) {
        this.direction = direction;
    }
}
