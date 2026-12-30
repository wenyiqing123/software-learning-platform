package edu.wfust.learning.platform.search;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 面向 5 张既有长文本业务表的只读检索与索引投影 Mapper（零 DDL、严格权限隔离）。
 */
@Mapper
public interface LongTextSearchMapper {

    class SectionDocRow {
        public Long id;
        public Long courseId;
        public Long knowledgePointId;
        public String title;
        public String objectivesJson;
        public String contentJson;
        public String courseName;
        public String kpName;
    }

    class MicroLessonDocRow {
        public Long id;
        public Long courseId;
        public Long sectionId;
        public Long knowledgePointId;
        public String title;
        public String summary;
        public String generatedText;
        public String courseName;
        public LocalDateTime updatedAt;
    }

    class NoteDocRow {
        public Long id;
        public Long userId;
        public Long sectionId;
        public Long knowledgePointId;
        public String title;
        public String content;
        public String tagsJson;
        public LocalDateTime updatedAt;
    }

    class TutorMessageDocRow {
        public Long id;
        public Long sessionId;
        public Long userId;
        public String sessionTitle;
        public String role;
        public String content;
        public LocalDateTime createdAt;
    }

    class TeacherQaDocRow {
        public Long id;
        public Long studentId;
        public Long sessionId;
        public String questionText;
        public String teacherReply;
        public String knowledgePointHint;
        public String status;
        public LocalDateTime updatedAt;
    }

    @Select("""
            SELECT s.id, s.course_id AS courseId, s.knowledge_point_id AS knowledgePointId,
                   s.title, s.objectives_json AS objectivesJson, s.content_json AS contentJson,
                   c.name AS courseName, COALESCE(kp.name, '') AS kpName
            FROM course_study_section s
            JOIN course c ON c.id = s.course_id AND c.enabled = TRUE
            LEFT JOIN knowledge_point kp ON kp.id = s.knowledge_point_id
            ORDER BY s.id ASC
            """)
    List<SectionDocRow> findAllEnabledSections();

    @Select("""
            SELECT s.id, s.course_id AS courseId, s.knowledge_point_id AS knowledgePointId,
                   s.title, s.objectives_json AS objectivesJson, s.content_json AS contentJson,
                   c.name AS courseName, COALESCE(kp.name, '') AS kpName
            FROM course_study_section s
            JOIN course c ON c.id = s.course_id AND c.enabled = TRUE
            LEFT JOIN knowledge_point kp ON kp.id = s.knowledge_point_id
            WHERE s.id = #{id}
            """)
    SectionDocRow findSectionById(@Param("id") long id);

    @Select("""
            SELECT m.id, m.course_id AS courseId, m.section_id AS sectionId,
                   s.knowledge_point_id AS knowledgePointId, m.title, m.summary,
                   m.generated_text AS generatedText, c.name AS courseName, m.updated_at AS updatedAt
            FROM micro_lesson_draft m
            JOIN course c ON c.id = m.course_id AND c.enabled = TRUE
            LEFT JOIN course_study_section s ON s.id = m.section_id
            WHERE m.status = 'PUBLISHED'
            ORDER BY m.id ASC
            """)
    List<MicroLessonDocRow> findAllPublishedMicroLessons();

    @Select("""
            SELECT m.id, m.course_id AS courseId, m.section_id AS sectionId,
                   s.knowledge_point_id AS knowledgePointId, m.title, m.summary,
                   m.generated_text AS generatedText, c.name AS courseName, m.updated_at AS updatedAt
            FROM micro_lesson_draft m
            JOIN course c ON c.id = m.course_id AND c.enabled = TRUE
            LEFT JOIN course_study_section s ON s.id = m.section_id
            WHERE m.id = #{id} AND m.status = 'PUBLISHED'
            """)
    MicroLessonDocRow findPublishedMicroLessonById(@Param("id") long id);

    @Select("""
            SELECT id, user_id AS userId, section_id AS sectionId, knowledge_point_id AS knowledgePointId,
                   title, content, tags_json AS tagsJson, updated_at AS updatedAt
            FROM learning_note
            ORDER BY id ASC
            """)
    List<NoteDocRow> findAllNotes();

    @Select("""
            SELECT id, user_id AS userId, section_id AS sectionId, knowledge_point_id AS knowledgePointId,
                   title, content, tags_json AS tagsJson, updated_at AS updatedAt
            FROM learning_note
            WHERE id = #{id}
            """)
    NoteDocRow findNoteById(@Param("id") long id);

    @Select("""
            SELECT m.id, m.session_id AS sessionId, s.user_id AS userId,
                   s.title AS sessionTitle, m.role, m.content, m.created_at AS createdAt
            FROM ai_message m
            JOIN ai_session s ON s.id = m.session_id
            ORDER BY m.id ASC
            """)
    List<TutorMessageDocRow> findAllTutorMessages();

    @Select("""
            SELECT m.id, m.session_id AS sessionId, s.user_id AS userId,
                   s.title AS sessionTitle, m.role, m.content, m.created_at AS createdAt
            FROM ai_message m
            JOIN ai_session s ON s.id = m.session_id
            WHERE m.id = #{id}
            """)
    TutorMessageDocRow findTutorMessageById(@Param("id") long id);

    @Select("""
            SELECT id, student_id AS studentId, tutor_session_id AS sessionId,
                   question_text AS questionText, teacher_reply AS teacherReply,
                   knowledge_point_hint AS knowledgePointHint, status, updated_at AS updatedAt
            FROM tutor_unresolved_question
            ORDER BY id ASC
            """)
    List<TeacherQaDocRow> findAllTeacherQa();

    @Select("""
            SELECT id, student_id AS studentId, tutor_session_id AS sessionId,
                   question_text AS questionText, teacher_reply AS teacherReply,
                   knowledge_point_hint AS knowledgePointHint, status, updated_at AS updatedAt
            FROM tutor_unresolved_question
            WHERE id = #{id}
            """)
    TeacherQaDocRow findTeacherQaById(@Param("id") long id);

    // ==================== 定时增量对账查询（按更新时间游标限量扫描，零 DDL） ====================

    @Select("""
            SELECT m.id, m.course_id AS courseId, m.section_id AS sectionId,
                   s.knowledge_point_id AS knowledgePointId, m.title, m.summary,
                   m.generated_text AS generatedText, c.name AS courseName, m.updated_at AS updatedAt
            FROM micro_lesson_draft m
            JOIN course c ON c.id = m.course_id AND c.enabled = TRUE
            LEFT JOIN course_study_section s ON s.id = m.section_id
            WHERE m.status = 'PUBLISHED' AND m.updated_at >= #{since}
            ORDER BY m.updated_at ASC, m.id ASC
            LIMIT 200
            """)
    List<MicroLessonDocRow> findPublishedMicroLessonsUpdatedSince(@Param("since") LocalDateTime since);

    @Select("""
            SELECT id, user_id AS userId, section_id AS sectionId, knowledge_point_id AS knowledgePointId,
                   title, content, tags_json AS tagsJson, updated_at AS updatedAt
            FROM learning_note
            WHERE updated_at >= #{since}
            ORDER BY updated_at ASC, id ASC
            LIMIT 200
            """)
    List<NoteDocRow> findNotesUpdatedSince(@Param("since") LocalDateTime since);

    @Select("""
            SELECT m.id, m.session_id AS sessionId, s.user_id AS userId,
                   s.title AS sessionTitle, m.role, m.content, m.created_at AS createdAt
            FROM ai_message m
            JOIN ai_session s ON s.id = m.session_id
            WHERE m.created_at >= #{since}
            ORDER BY m.created_at ASC, m.id ASC
            LIMIT 200
            """)
    List<TutorMessageDocRow> findTutorMessagesCreatedSince(@Param("since") LocalDateTime since);

    @Select("""
            SELECT id, student_id AS studentId, tutor_session_id AS sessionId,
                   question_text AS questionText, teacher_reply AS teacherReply,
                   knowledge_point_hint AS knowledgePointHint, status, updated_at AS updatedAt
            FROM tutor_unresolved_question
            WHERE updated_at >= #{since}
            ORDER BY updated_at ASC, id ASC
            LIMIT 200
            """)
    List<TeacherQaDocRow> findTeacherQaUpdatedSince(@Param("since") LocalDateTime since);

    // ==================== MySQL 兜底检索（严格参数化与账号隔离） ====================

    @Select("""
            SELECT s.id, s.course_id AS courseId, s.knowledge_point_id AS knowledgePointId,
                   s.title, s.objectives_json AS objectivesJson, s.content_json AS contentJson,
                   c.name AS courseName, COALESCE(kp.name, '') AS kpName
            FROM course_study_section s
            JOIN course c ON c.id = s.course_id AND c.enabled = TRUE
            LEFT JOIN knowledge_point kp ON kp.id = s.knowledge_point_id
            WHERE LOWER(s.title) LIKE CONCAT('%', LOWER(#{keyword}), '%')
               OR LOWER(s.content_json) LIKE CONCAT('%', LOWER(#{keyword}), '%')
               OR LOWER(s.objectives_json) LIKE CONCAT('%', LOWER(#{keyword}), '%')
               OR LOWER(COALESCE(kp.name, '')) LIKE CONCAT('%', LOWER(#{keyword}), '%')
            ORDER BY s.id ASC
            LIMIT #{limit}
            """)
    List<SectionDocRow> searchSectionsFallback(@Param("keyword") String keyword, @Param("limit") int limit);

    @Select("""
            SELECT m.id, m.course_id AS courseId, m.section_id AS sectionId,
                   s.knowledge_point_id AS knowledgePointId, m.title, m.summary,
                   m.generated_text AS generatedText, c.name AS courseName, m.updated_at AS updatedAt
            FROM micro_lesson_draft m
            JOIN course c ON c.id = m.course_id AND c.enabled = TRUE
            LEFT JOIN course_study_section s ON s.id = m.section_id
            WHERE m.status = 'PUBLISHED'
              AND (LOWER(m.title) LIKE CONCAT('%', LOWER(#{keyword}), '%')
                OR LOWER(m.summary) LIKE CONCAT('%', LOWER(#{keyword}), '%')
                OR LOWER(m.generated_text) LIKE CONCAT('%', LOWER(#{keyword}), '%'))
            ORDER BY m.id DESC
            LIMIT #{limit}
            """)
    List<MicroLessonDocRow> searchMicroLessonsFallback(@Param("keyword") String keyword, @Param("limit") int limit);

    @Select("""
            SELECT id, user_id AS userId, section_id AS sectionId, knowledge_point_id AS knowledgePointId,
                   title, content, tags_json AS tagsJson, updated_at AS updatedAt
            FROM learning_note
            WHERE user_id = #{userId}
              AND (LOWER(title) LIKE CONCAT('%', LOWER(#{keyword}), '%')
                OR LOWER(content) LIKE CONCAT('%', LOWER(#{keyword}), '%')
                OR LOWER(COALESCE(tags_json, '')) LIKE CONCAT('%', LOWER(#{keyword}), '%'))
            ORDER BY updated_at DESC, id DESC
            LIMIT #{limit}
            """)
    List<NoteDocRow> searchNotesFallback(@Param("userId") long userId, @Param("keyword") String keyword, @Param("limit") int limit);

    @Select("""
            SELECT m.id, m.session_id AS sessionId, s.user_id AS userId,
                   s.title AS sessionTitle, m.role, m.content, m.created_at AS createdAt
            FROM ai_message m
            JOIN ai_session s ON s.id = m.session_id
            WHERE s.user_id = #{userId}
              AND (LOWER(m.content) LIKE CONCAT('%', LOWER(#{keyword}), '%')
                OR LOWER(s.title) LIKE CONCAT('%', LOWER(#{keyword}), '%'))
            ORDER BY m.id DESC
            LIMIT #{limit}
            """)
    List<TutorMessageDocRow> searchTutorMessagesFallback(@Param("userId") long userId, @Param("keyword") String keyword, @Param("limit") int limit);

    @Select("""
            <script>
            SELECT id, student_id AS studentId, tutor_session_id AS sessionId,
                   question_text AS questionText, teacher_reply AS teacherReply,
                   knowledge_point_hint AS knowledgePointHint, status, updated_at AS updatedAt
            FROM tutor_unresolved_question
            WHERE (
                <if test="isAdmin">1 = 1</if>
                <if test="!isAdmin">status = 'RESOLVED' OR student_id = #{userId}</if>
            )
              AND (LOWER(question_text) LIKE CONCAT('%', LOWER(#{keyword}), '%')
                OR LOWER(COALESCE(teacher_reply, '')) LIKE CONCAT('%', LOWER(#{keyword}), '%')
                OR LOWER(COALESCE(knowledge_point_hint, '')) LIKE CONCAT('%', LOWER(#{keyword}), '%'))
            ORDER BY updated_at DESC, id DESC
            LIMIT #{limit}
            </script>
            """)
    List<TeacherQaDocRow> searchTeacherQaFallback(@Param("userId") long userId, @Param("isAdmin") boolean isAdmin, @Param("keyword") String keyword, @Param("limit") int limit);
}
