package org.gregochr.liminal.service;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

@Component
public class SonosSignatureVerifier {

    public boolean verify(String seqId, String namespace, String type,
                          String targetType, String targetValue,
                          String clientId, String clientSecret,
                          String receivedSignature) {
        if (receivedSignature == null || receivedSignature.isEmpty()) {
            return false;
        }

        String concat = nullSafe(seqId)
                + nullSafe(namespace)
                + nullSafe(type)
                + nullSafe(targetType)
                + nullSafe(targetValue)
                + nullSafe(clientId)
                + nullSafe(clientSecret);

        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(concat.getBytes(StandardCharsets.UTF_8));
            String computed = Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
            return computed.equals(receivedSignature);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private String nullSafe(String value) {
        return value != null ? value : "";
    }
}
