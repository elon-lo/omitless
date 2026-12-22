package com.yu.omitless.common.handler;

import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yu.omitless.auth.domain.entity.AppUser;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.reflection.SystemMetaObject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证插入时填充删除标记与时间字段, 更新时刷新更新时间
 *
 * @author elonlo
 * @since 0.1.0
 */
class CommonMetaObjectHandlerTest {
    /**
     * 待测试的公共字段填充器
     */
    private final CommonMetaObjectHandler handler = new CommonMetaObjectHandler();

    @BeforeAll
    static void initializeMybatisPlusMetadata() {
        if (TableInfoHelper.getTableInfo(AppUser.class) == null) {
            TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new Configuration(), "test"), AppUser.class);
        }
    }

    @Test
    void fillsDeletedAndTimestampsOnInsert() {
        AppUser user = new AppUser();

        handler.insertFill(SystemMetaObject.forObject(user));

        assertEquals(0, user.getDeleted());
        assertNotNull(user.getCreateTime());
        assertNotNull(user.getUpdateTime());
    }

    @Test
    void fillsUpdateTimeOnUpdate() {
        AppUser user = new AppUser();
        OffsetDateTime before = OffsetDateTime.now().minusMinutes(1);
        user.setUpdateTime(before);

        handler.updateFill(SystemMetaObject.forObject(user));

        assertNotNull(user.getUpdateTime());
        assertTrue(user.getUpdateTime().isAfter(before));
    }
}
