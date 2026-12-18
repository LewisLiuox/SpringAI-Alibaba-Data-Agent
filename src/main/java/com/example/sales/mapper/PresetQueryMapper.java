package com.example.sales.mapper;

import com.example.sales.entity.PresetQuery;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 预设查询数据访问接口：只声明 SQL 与参数/结果映射，具体实现类由 MyBatis 在运行期动态生成。
 */
@Mapper
public interface PresetQueryMapper {

    /**
     * 示例 1（动态 SQL + 分页）：按条件查询预设查询列表。
     * <script> 中的 <if> 只在 activeOnly 为 true 时才拼出 WHERE 子句。
     */
    @Select("""
            <script>
            SELECT id, title, default_status, default_sort_by, sort_order, is_active, created_at, updated_at
            FROM preset_query
            <if test="activeOnly">
                WHERE is_active = TRUE
            </if>
            ORDER BY sort_order ASC, id ASC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<PresetQuery> selectPage(
            @Param("activeOnly") boolean activeOnly,
            @Param("limit") int limit,
            @Param("offset") int offset);

    /**
     * 示例 2：统计符合条件的预设查询总条数（供分页和数量规则使用）。
     */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM preset_query
            <if test="activeOnly">
                WHERE is_active = TRUE
            </if>
            </script>
            """)
    long countAll(@Param("activeOnly") boolean activeOnly);

    /**
     * 示例 3（动态局部更新）：只更新传入对象中非 null 的字段，并自动去掉末尾多余逗号。
     */
    @Update("""
            <script>
            UPDATE preset_query
            <set>
                <if test="title != null">title = #{title},</if>
                <if test="defaultStatus != null">default_status = #{defaultStatus},</if>
                <if test="defaultSortBy != null">default_sort_by = #{defaultSortBy},</if>
                <if test="sortOrder != null">sort_order = #{sortOrder},</if>
                <if test="isActive != null">is_active = #{isActive},</if>
                updated_at = CURRENT_TIMESTAMP
            </set>
            WHERE id = #{id}
            </script>
            """)
    int update(PresetQuery presetQuery);

    @Select("""
            SELECT id, title, default_status, default_sort_by, sort_order, is_active, created_at, updated_at
            FROM preset_query
            WHERE id = #{id}
            """)
    PresetQuery selectById(@Param("id") Long id);

    @Insert("""
            INSERT INTO preset_query (title, default_status, default_sort_by, sort_order, is_active)
            VALUES (#{title}, #{defaultStatus}, #{defaultSortBy}, #{sortOrder}, #{isActive})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id", keyColumn = "id")
    int insert(PresetQuery presetQuery);

    @Delete("DELETE FROM preset_query WHERE id = #{id}")
    int deleteById(@Param("id") Long id);

    @Delete("DELETE FROM preset_query")
    int deleteAll();
}
