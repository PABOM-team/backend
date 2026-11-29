package com.pabom.backend.event.export.application;

import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.global.error.GlobalErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.function.Function;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class ExportUserKey {

    private final byte[] secret;

    public ExportUserKey(@Value("${app.exports.hmac-secret:}") String secret) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    public Function<Long, String> forDownload() {
        if (secret.length < 32) {
            throw new BusinessException(GlobalErrorCode.INTERNAL_SERVER_ERROR);
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, mac.getAlgorithm()));
            return id -> id == null ? null : "u_" + HexFormat.of().formatHex(
                    mac.doFinal(Long.toString(id).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
