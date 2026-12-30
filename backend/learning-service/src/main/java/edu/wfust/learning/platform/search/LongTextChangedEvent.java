package edu.wfust.learning.platform.search;

/**
 * 事务提交后触发 Elasticsearch 增量索引同步的轻量应用事件。
 */
public record LongTextChangedEvent(SearchModels.DocType docType, long sourceId, Action action) {
    public enum Action {
        UPSERT,
        DELETE,
        DELETE_BY_SESSION
    }

    public static LongTextChangedEvent upsert(SearchModels.DocType docType, long sourceId) {
        return new LongTextChangedEvent(docType, sourceId, Action.UPSERT);
    }

    public static LongTextChangedEvent delete(SearchModels.DocType docType, long sourceId) {
        return new LongTextChangedEvent(docType, sourceId, Action.DELETE);
    }

    public static LongTextChangedEvent deleteSessionMessages(long sessionId) {
        return new LongTextChangedEvent(SearchModels.DocType.TUTOR_MESSAGE, sessionId, Action.DELETE_BY_SESSION);
    }
}
