package edu.wfust.learning.platform.notes;

import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
public interface LearningNotesMapper {
    @Select({
        "<script>",
        "SELECT id,user_id AS userId,section_id AS sectionId,knowledge_point_id AS knowledgePointId,title,content,tags_json AS tagsJson,created_at AS createdAt,updated_at AS updatedAt",
        "FROM learning_note WHERE user_id=#{userId}",
        "<if test='sectionId != null'> AND section_id=#{sectionId}</if>",
        "<if test='knowledgePointId != null'> AND knowledge_point_id=#{knowledgePointId}</if>",
        "ORDER BY updated_at DESC,id DESC LIMIT 100",
        "</script>"
    })
    List<NoteRow> list(@Param("userId") Long userId, @Param("sectionId") Long sectionId, @Param("knowledgePointId") Long knowledgePointId);

    @Select("SELECT id,user_id AS userId,section_id AS sectionId,knowledge_point_id AS knowledgePointId,title,content,tags_json AS tagsJson,created_at AS createdAt,updated_at AS updatedAt FROM learning_note WHERE id=#{id} AND user_id=#{userId}")
    NoteRow owned(@Param("id") Long id, @Param("userId") Long userId);

    @Select("SELECT id,user_id AS userId,section_id AS sectionId,knowledge_point_id AS knowledgePointId,title,content,tags_json AS tagsJson,created_at AS createdAt,updated_at AS updatedAt FROM learning_note WHERE user_id=#{userId} AND (title LIKE CONCAT('%', #{marker}, '%') OR content LIKE CONCAT('%', #{marker}, '%')) ORDER BY id ASC LIMIT 1")
    NoteRow findByUserAndMarker(@Param("userId") Long userId, @Param("marker") String marker);

    @Insert("INSERT INTO learning_note(user_id,section_id,knowledge_point_id,title,content,tags_json) VALUES(#{userId},#{sectionId},#{knowledgePointId},#{title},#{content},#{tagsJson})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(NoteRow row);

    @Update("UPDATE learning_note SET section_id=#{sectionId},knowledge_point_id=#{knowledgePointId},title=#{title},content=#{content},tags_json=#{tagsJson},updated_at=CURRENT_TIMESTAMP(6) WHERE id=#{id} AND user_id=#{userId}")
    int update(NoteRow row);

    @Delete("DELETE FROM learning_note WHERE id=#{id} AND user_id=#{userId}")
    int delete(@Param("id") Long id, @Param("userId") Long userId);

    @Select("SELECT COUNT(*) FROM course_study_section WHERE id=#{id}")
    int sectionExists(@Param("id") Long id);

    @Select("SELECT knowledge_point_id FROM course_study_section WHERE id=#{sectionId}")
    Long findKnowledgePointIdBySection(@Param("sectionId") Long sectionId);

    @Select("SELECT COUNT(*) FROM knowledge_point WHERE id=#{id} AND enabled=TRUE")
    int pointExists(@Param("id") Long id);

    @Select("SELECT COUNT(*) FROM learning_section_bookmark WHERE user_id=#{userId} AND section_id=#{targetId}")
    int sectionBookmarked(@Param("userId") Long userId, @Param("targetId") Long targetId);

    @Insert("INSERT INTO learning_section_bookmark(user_id,section_id) VALUES(#{userId},#{targetId})")
    int addSectionBookmark(@Param("userId") Long userId, @Param("targetId") Long targetId);

    @Delete("DELETE FROM learning_section_bookmark WHERE user_id=#{userId} AND section_id=#{targetId}")
    int removeSectionBookmark(@Param("userId") Long userId, @Param("targetId") Long targetId);

    @Select("SELECT COUNT(*) FROM learning_point_bookmark WHERE user_id=#{userId} AND knowledge_point_id=#{targetId}")
    int pointBookmarked(@Param("userId") Long userId, @Param("targetId") Long targetId);

    @Insert("INSERT INTO learning_point_bookmark(user_id,knowledge_point_id) VALUES(#{userId},#{targetId})")
    int addPointBookmark(@Param("userId") Long userId, @Param("targetId") Long targetId);

    @Delete("DELETE FROM learning_point_bookmark WHERE user_id=#{userId} AND knowledge_point_id=#{targetId}")
    int removePointBookmark(@Param("userId") Long userId, @Param("targetId") Long targetId);

    @Select({
        "SELECT 'SECTION' AS targetType, b.section_id AS targetId, s.title AS title,",
        "s.course_id AS courseId, c.name AS courseName, s.knowledge_point_id AS knowledgePointId,",
        "kp.name AS knowledgePointName, kp.graph_entity AS graphEntity, b.created_at AS createdAt",
        "FROM learning_section_bookmark b",
        "JOIN course_study_section s ON s.id = b.section_id",
        "JOIN course c ON c.id = s.course_id",
        "LEFT JOIN knowledge_point kp ON kp.id = s.knowledge_point_id",
        "WHERE b.user_id = #{userId}",
        "ORDER BY b.created_at DESC"
    })
    List<BookmarkRow> listSectionBookmarks(@Param("userId") Long userId);

    @Select({
        "SELECT 'KNOWLEDGE_POINT' AS targetType, b.knowledge_point_id AS targetId, kp.name AS title,",
        "kp.course_id AS courseId, c.name AS courseName, kp.id AS knowledgePointId,",
        "kp.name AS knowledgePointName, kp.graph_entity AS graphEntity, b.created_at AS createdAt",
        "FROM learning_point_bookmark b",
        "JOIN knowledge_point kp ON kp.id = b.knowledge_point_id",
        "JOIN course c ON c.id = kp.course_id",
        "WHERE b.user_id = #{userId}",
        "ORDER BY b.created_at DESC"
    })
    List<BookmarkRow> listPointBookmarks(@Param("userId") Long userId);

    class BookmarkRow {
        private String targetType, title, courseName, knowledgePointName, graphEntity;
        private Long targetId, courseId, knowledgePointId;
        private java.time.LocalDateTime createdAt;
        public String getTargetType() { return targetType; } public void setTargetType(String value) { targetType = value; }
        public Long getTargetId() { return targetId; } public void setTargetId(Long value) { targetId = value; }
        public String getTitle() { return title; } public void setTitle(String value) { title = value; }
        public Long getCourseId() { return courseId; } public void setCourseId(Long value) { courseId = value; }
        public String getCourseName() { return courseName; } public void setCourseName(String value) { courseName = value; }
        public Long getKnowledgePointId() { return knowledgePointId; } public void setKnowledgePointId(Long value) { knowledgePointId = value; }
        public String getKnowledgePointName() { return knowledgePointName; } public void setKnowledgePointName(String value) { knowledgePointName = value; }
        public String getGraphEntity() { return graphEntity; } public void setGraphEntity(String value) { graphEntity = value; }
        public java.time.LocalDateTime getCreatedAt() { return createdAt; } public void setCreatedAt(java.time.LocalDateTime value) { createdAt = value; }
    }

    class NoteRow {
        private Long id,userId,sectionId,knowledgePointId;
        private String title,content,tagsJson;
        private java.time.LocalDateTime createdAt,updatedAt;
        public Long getId(){return id;} public void setId(Long value){id=value;}
        public Long getUserId(){return userId;} public void setUserId(Long value){userId=value;}
        public Long getSectionId(){return sectionId;} public void setSectionId(Long value){sectionId=value;}
        public Long getKnowledgePointId(){return knowledgePointId;} public void setKnowledgePointId(Long value){knowledgePointId=value;}
        public String getTitle(){return title;} public void setTitle(String value){title=value;}
        public String getContent(){return content;} public void setContent(String value){content=value;}
        public String getTagsJson(){return tagsJson;} public void setTagsJson(String value){tagsJson=value;}
        public java.time.LocalDateTime getCreatedAt(){return createdAt;} public void setCreatedAt(java.time.LocalDateTime value){createdAt=value;}
        public java.time.LocalDateTime getUpdatedAt(){return updatedAt;} public void setUpdatedAt(java.time.LocalDateTime value){updatedAt=value;}
    }
}
