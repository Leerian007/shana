package com.shana.api.identity;

import com.shana.common.api.ErrorCode;
import com.shana.common.exception.BusinessException;
import com.shana.core.identity.PersonalPrincipal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Component
public class HttpOwnerIdentity {

    private final String ownerKey;

    public HttpOwnerIdentity(@Value("${shana.identity.api-key:}") String ownerKey) {
        this.ownerKey = ownerKey;
    }

    public PersonalPrincipal web(String authorization) {
        requireBearer(authorization, ownerKey);
        return PersonalPrincipal.web();
    }

    public PersonalPrincipal openAi(String authorization, String channelKey) {
        requireBearer(authorization, channelKey == null || channelKey.isBlank() ? ownerKey : channelKey);
        return PersonalPrincipal.openAi();
    }

    private static void requireBearer(String authorization, String key) {
        String header = authorization == null ? "" : authorization.strip();
        String provided = header.regionMatches(true, 0, "Bearer ", 0, 7) ? header.substring(7).strip() : "";
        if (key == null || key.isBlank() || provided.isEmpty() || !MessageDigest.isEqual(
                key.strip().getBytes(StandardCharsets.UTF_8), provided.getBytes(StandardCharsets.UTF_8))) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "无效的 API Key");
        }
    }
}
