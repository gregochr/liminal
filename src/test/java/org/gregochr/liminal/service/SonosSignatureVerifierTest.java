package org.gregochr.liminal.service;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

class SonosSignatureVerifierTest {

    private final SonosSignatureVerifier verifier = new SonosSignatureVerifier();

    @Test
    void verify_acceptsValidSignature() throws Exception {
        String seqId = "42";
        String namespace = "playback";
        String type = "playbackStatus";
        String targetType = "groupId";
        String targetValue = "group-1";
        String clientId = "my-client-id";
        String clientSecret = "my-client-secret";

        String signature = computeSignature(seqId, namespace, type, targetType, targetValue, clientId, clientSecret);

        assertThat(verifier.verify(seqId, namespace, type, targetType, targetValue,
                clientId, clientSecret, signature)).isTrue();
    }

    @Test
    void verify_rejectsInvalidSignature() {
        assertThat(verifier.verify("42", "playback", "playbackStatus", "groupId", "group-1",
                "client-id", "client-secret", "invalid-signature")).isFalse();
    }

    @Test
    void verify_rejectsNullSignature() {
        assertThat(verifier.verify("42", "playback", "playbackStatus", "groupId", "group-1",
                "client-id", "client-secret", null)).isFalse();
    }

    @Test
    void verify_rejectsEmptySignature() {
        assertThat(verifier.verify("42", "playback", "playbackStatus", "groupId", "group-1",
                "client-id", "client-secret", "")).isFalse();
    }

    @Test
    void verify_handlesNullFields() throws Exception {
        // Null fields treated as empty strings in concatenation
        String signature = computeSignature("", "playback", "", "", "group-1", "cid", "csec");

        assertThat(verifier.verify(null, "playback", null, null, "group-1",
                "cid", "csec", signature)).isTrue();
    }

    @Test
    void verify_rejectsTamperedSeqId() throws Exception {
        String signature = computeSignature("42", "playback", "status", "groupId", "group-1", "cid", "csec");

        // Tamper with seqId
        assertThat(verifier.verify("99", "playback", "status", "groupId", "group-1",
                "cid", "csec", signature)).isFalse();
    }

    @Test
    void verify_rejectsTamperedNamespace() throws Exception {
        String signature = computeSignature("42", "playback", "status", "groupId", "group-1", "cid", "csec");

        assertThat(verifier.verify("42", "groupVolume", "status", "groupId", "group-1",
                "cid", "csec", signature)).isFalse();
    }

    private String computeSignature(String seqId, String namespace, String type,
                                     String targetType, String targetValue,
                                     String clientId, String clientSecret) throws Exception {
        String concat = seqId + namespace + type + targetType + targetValue + clientId + clientSecret;
        byte[] hash = MessageDigest.getInstance("SHA-256")
                .digest(concat.getBytes(StandardCharsets.UTF_8));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
    }
}
