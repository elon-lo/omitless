package com.yu.omitless.plan.service.impl;

import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yu.omitless.plan.domain.entity.PackingItem;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.scripting.xmltags.XMLLanguageDriver;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证清空推荐说明时生成的更新 SQL
 *
 * @author elonlo
 * @since 0.1.0
 */
class PackingItemPersistenceTest {
    @Test
    void includesEmptyRecommendationNoteInUpdateSql() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        TableInfo table = TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(configuration, "packing-item-test"), PackingItem.class);
        String fieldSql = table.getFieldList().stream()
                .filter(field -> field.getProperty().equals("recommendationNote"))
                .findFirst().orElseThrow().getSqlSet("");
        PackingItem item = new PackingItem();
        item.setRecommendationNote("");
        String sql = new XMLLanguageDriver()
                .createSqlSource(configuration, "<script>UPDATE packing_item SET " + fieldSql + "</script>", PackingItem.class)
                .getBoundSql(item).getSql();

        assertTrue(sql.contains("recommendation_note="), "清空说明必须写入数据库");
    }
}
