package com.pabom.backend.event.domain.entity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.pabom.backend.event.domain.type.EventPlatform;
import com.pabom.backend.event.domain.type.EventSource;
import com.pabom.backend.event.domain.type.EventType;
import jakarta.persistence.Column;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.UniqueConstraint;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
// 기존 로그인 조회와 탈퇴 익명화를 유지하면서 하나의 엔티티로 모든 사용 이벤트를 매핑한다.
@Table(name = "events", uniqueConstraints = @UniqueConstraint(name = "uk_events_event_uid", columnNames = "event_uid"))
public class LoginEvent {

    public static final String EVENT_CODE = "EV-02";
    public static final String EVENT_NAME = "login_succeeded";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_code", nullable = false, length = 20)
    private String eventCode;

    @Column(name = "event_name", nullable = false, length = 100)
    private String eventName;

    @Column(name = "user_id")
    private Long userId;

    @Column(name = "is_new_user", nullable = false)
    private boolean newUser;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "event_uid", nullable = false, length = 36)
    private String eventUid;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private EventSource source;

    @Column(name = "device_id", length = 36)
    private String deviceId;

    @Column(name = "session_id", length = 36)
    private String sessionId;

    @Column(name = "screen_id", length = 100)
    private String screenId;

    @Column(name = "app_version", length = 100)
    private String appVersion;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "props_json")
    private JsonNode props;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(length = 10)
    private EventPlatform platform;

    @Column(name = "clock_skew", nullable = false)
    private boolean clockSkew;

    protected LoginEvent() {
    }

    private LoginEvent(EventType type, UUID uid, Long userId, Instant occurredAt,
                       Instant receivedAt, JsonNode props, boolean newUser) {
        this.eventCode = type.code();
        this.eventName = type.eventName();
        this.source = type.source();
        this.eventUid = uid.toString();
        this.userId = userId;
        this.occurredAt = occurredAt;
        this.receivedAt = receivedAt;
        this.props = props;
        this.newUser = newUser;
    }

    public static LoginEvent succeeded(Long userId, boolean newUser, Instant occurredAt) {
        return server(EventType.LOGIN_SUCCEEDED, userId, occurredAt, occurredAt,
                JsonNodeFactory.instance.objectNode().put("is_new_user", newUser));
    }

    public static LoginEvent server(EventType type, Long userId, Instant occurredAt,
                                    Instant receivedAt, JsonNode props) {
        // 로그인 이벤트에만 기존 is_new_user 컬럼의 의미를 유지한다.
        boolean newUser = type == EventType.LOGIN_SUCCEEDED && props.path("is_new_user").asBoolean();
        return new LoginEvent(type, UUID.randomUUID(), userId, occurredAt, receivedAt, props, newUser);
    }

    public static LoginEvent client(EventType type, UUID uid, Long userId, Instant occurredAt,
                                    Instant receivedAt, UUID deviceId, UUID sessionId,
                                    String screenId, String appVersion, EventPlatform platform,
                                    boolean clockSkew, JsonNode props) {
        LoginEvent event = new LoginEvent(type, uid, userId, occurredAt, receivedAt, props, false);
        event.deviceId = deviceId.toString();
        event.sessionId = sessionId.toString();
        event.screenId = screenId;
        event.appVersion = appVersion;
        event.platform = platform;
        event.clockSkew = clockSkew;
        return event;
    }

    public static LoginEvent client(EventType type, UUID uid, Long userId, Instant occurredAt,
                                    Instant receivedAt, UUID deviceId, UUID sessionId,
                                    String screenId, String appVersion, JsonNode props) {
        return client(type, uid, userId, occurredAt, receivedAt, deviceId, sessionId,
                screenId, appVersion, null, false, props);
    }

    public String getEventCode() {
        return eventCode;
    }

    public String getEventName() {
        return eventName;
    }

    public void anonymize() {
        userId = null;
    }

    public Long getUserId() {
        return userId;
    }

    public boolean isNewUser() {
        return newUser;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }
}
