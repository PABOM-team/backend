package db.migration;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.sql.PreparedStatement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V20261130000200__backfill_revision_photo_references extends BaseJavaMigration {

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .build();

    @Override
    public Integer getChecksum() {
        return 20261130;
    }

    @Override
    public void migrate(Context context) throws Exception {
        try (var select = context.getConnection().prepareStatement("""
                SELECT id, before_json, after_json FROM care_record_revisions
                WHERE id > ? ORDER BY id LIMIT 500
                """);
                var update = context.getConnection().prepareStatement("""
                        UPDATE care_record_revisions
                        SET before_photo_file_id = ?, after_photo_file_id = ?, photo_refs_unknown = ?
                        WHERE id = ?
                        """)) {
            long cursor = 0;
            while (true) {
                List<Snapshot> page = new ArrayList<>();
                select.setLong(1, cursor);
                try (var rows = select.executeQuery()) {
                    while (rows.next()) {
                        page.add(new Snapshot(rows.getLong(1), rows.getString(2), rows.getString(3)));
                    }
                }
                if (page.isEmpty()) {
                    return;
                }
                for (Snapshot row : page) {
                    cursor = row.id();
                    // 누락되거나 해석할 수 없는 스냅샷은 참조 없음으로 간주하지 않는다.
                    Optional<JsonNode> before = photo(row.before());
                    Optional<JsonNode> after = photo(row.after());
                    if (before.isPresent() || after.isPresent()) {
                        bindPhoto(update, 1, before.orElse(null));
                        bindPhoto(update, 2, after.orElse(null));
                        update.setBoolean(3, before.isEmpty() || after.isEmpty());
                        update.setLong(4, row.id());
                        update.addBatch();
                    }
                }
                update.executeBatch();
            }
        }
    }

    private static Optional<JsonNode> photo(String snapshot) {
        try {
            JsonNode node = JSON.readTree(snapshot);
            JsonNode photo = node == null ? null : node.get("photoFileId");
            if (photo != null && (photo.isNull() || (photo.isIntegralNumber() && photo.canConvertToLong()
                    && photo.longValue() > 0))) {
                return Optional.of(photo);
            }
        } catch (com.fasterxml.jackson.core.JsonProcessingException ignored) {
            // 기존 JSON은 수정하지 않고 미확인 상태로 보존한다.
        }
        return Optional.empty();
    }

    private static void bindPhoto(PreparedStatement statement, int parameter, JsonNode photo) throws Exception {
        if (photo == null || photo.isNull()) {
            statement.setNull(parameter, Types.BIGINT);
        } else {
            statement.setLong(parameter, photo.longValue());
        }
    }

    private record Snapshot(long id, String before, String after) {
    }
}
