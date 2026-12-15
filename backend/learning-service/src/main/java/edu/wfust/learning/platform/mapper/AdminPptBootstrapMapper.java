package edu.wfust.learning.platform.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 面向管理端 PPT 智能建课落库的章节、精读小节与教学看板配置 Mapper。
 * 严格兼容 H2 MySQL 模式与 MySQL 8，零新增 Flyway 迁移（完全复用 V24 既有表）。
 */
@Mapper
public interface AdminPptBootstrapMapper {

    class ChapterInsertRow {
        private Long id;
        private Long courseId;
        private String name;
        private String description;
        private Integer sortOrder;

        public Long getId() { return id; }
        public void setId(Long id) { this.id = id; }
        public Long getCourseId() { return courseId; }
        public void setCourseId(Long courseId) { this.courseId = courseId; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public Integer getSortOrder() { return sortOrder; }
        public void setSortOrder(Integer sortOrder) { this.sortOrder = sortOrder; }
    }

    class SectionInsertRow {
        private Long id;
        private Long courseId;
        private Long chapterId;
        private Long knowledgePointId;
        private String title;
        private String objectivesJson;
        private String contentJson;
        private String resourcesJson;
        private Integer sortOrder;

        public Long getId() { return id; }
        public void setId(Long id) { this.id = id; }
        public Long getCourseId() { return courseId; }
        public void setCourseId(Long courseId) { this.courseId = courseId; }
        public Long getChapterId() { return chapterId; }
        public void setChapterId(Long chapterId) { this.chapterId = chapterId; }
        public Long getKnowledgePointId() { return knowledgePointId; }
        public void setKnowledgePointId(Long knowledgePointId) { this.knowledgePointId = knowledgePointId; }
        public String getTitle() { return title; }
        public void setTitle(String title) { this.title = title; }
        public String getObjectivesJson() { return objectivesJson; }
        public void setObjectivesJson(String objectivesJson) { this.objectivesJson = objectivesJson; }
        public String getContentJson() { return contentJson; }
        public void setContentJson(String contentJson) { this.contentJson = contentJson; }
        public String getResourcesJson() { return resourcesJson; }
        public void setResourcesJson(String resourcesJson) { this.resourcesJson = resourcesJson; }
        public Integer getSortOrder() { return sortOrder; }
        public void setSortOrder(Integer sortOrder) { this.sortOrder = sortOrder; }
    }

    @Select("SELECT COUNT(*) FROM teaching_dashboard_config WHERE course_id=#{courseId}")
    int countDashboardConfig(@Param("courseId") Long courseId);

    @Insert("INSERT INTO teaching_dashboard_config (course_id, default_days, enabled) VALUES (#{courseId}, 7, TRUE)")
    int insertDashboardConfig(@Param("courseId") Long courseId);

    @Select("SELECT id FROM course_chapter WHERE course_id=#{courseId} AND name=#{name} ORDER BY id ASC LIMIT 1")
    Long findChapterIdByName(@Param("courseId") Long courseId, @Param("name") String name);

    @Select("SELECT COALESCE(MAX(sort_order), 0) FROM course_chapter WHERE course_id=#{courseId}")
    int maxChapterSortOrder(@Param("courseId") Long courseId);

    @Insert("INSERT INTO course_chapter (course_id, name, description, sort_order) VALUES (#{courseId}, #{name}, #{description}, #{sortOrder})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertChapter(ChapterInsertRow row);

    @Select("SELECT COALESCE(MAX(sort_order), 0) FROM knowledge_point WHERE course_id=#{courseId}")
    int maxKnowledgePointSortOrder(@Param("courseId") Long courseId);

    @Select("SELECT COALESCE(MAX(sort_order), 0) FROM course_study_section WHERE course_id=#{courseId}")
    int maxSectionSortOrder(@Param("courseId") Long courseId);

    @Select("SELECT id FROM course_study_section WHERE knowledge_point_id=#{knowledgePointId} LIMIT 1")
    Long findSectionIdByPointId(@Param("knowledgePointId") Long knowledgePointId);

    @Insert("""
        INSERT INTO course_study_section
            (course_id, chapter_id, knowledge_point_id, title, objectives_json, content_json, resources_json, sort_order)
        VALUES
            (#{courseId}, #{chapterId}, #{knowledgePointId}, #{title}, #{objectivesJson}, #{contentJson}, #{resourcesJson}, #{sortOrder})
        """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertStudySection(SectionInsertRow row);
}
