package com.yu.omitless.common.handler;

import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import org.apache.ibatis.reflection.MetaObject;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * 公共字段自动填充
 *
 * @author elonlo
 * @since 0.1.0
 */
@Component
public class CommonMetaObjectHandler implements MetaObjectHandler {

    /**
     * 插入时初始化删除标记、创建时间和更新时间
     */
    @Override
    public void insertFill(MetaObject metaObject) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        strictInsertFill(metaObject, "deleted", Integer.class, 0);
        strictInsertFill(metaObject, "createTime", OffsetDateTime.class, now);
        strictInsertFill(metaObject, "updateTime", OffsetDateTime.class, now);
    }

    /**
     * 更新数据时刷新更新时间
     */
    @Override
    public void updateFill(MetaObject metaObject) {
        setFieldValByName("updateTime", OffsetDateTime.now(ZoneOffset.UTC), metaObject);
    }
}
