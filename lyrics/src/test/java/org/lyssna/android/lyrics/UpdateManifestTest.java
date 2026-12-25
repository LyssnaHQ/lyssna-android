package org.lyssna.android.lyrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Arrays;
import java.util.Base64;
import java.util.Random;

public class UpdateManifestTest {
    private final KeyPair keys = keys();

    @Test public void readsASignedRelease() throws Exception {
        var release = release().put("spotify", "9.2.10.3040").put("images", new JSONObject().put("notes-1.webp", "b".repeat(64)));
        var update = UpdateManifest.read(envelope(release, keys), publicKey(keys));
        assertEquals("0.2.0", update.version());
        assertEquals("9.2.10.3040", update.spotify());
        assertEquals("releases/0.2.0/android-arm64/notes-1.webp", update.imagePath("notes-1.webp"));
    }

    @Test public void refusesOtherSignersAndChangedPayloads() throws Exception {
        byte[] signed = envelope(release(), keys);
        assertThrows(IOException.class, () -> UpdateManifest.read(signed, publicKey(keys())));
        var changed = new JSONObject(new String(signed, StandardCharsets.UTF_8));
        changed.put("payload", Base64.getEncoder().encodeToString(release().put("size", 7).toString().getBytes(StandardCharsets.UTF_8)));
        assertThrows(IOException.class, () -> UpdateManifest.read(changed.toString().getBytes(StandardCharsets.UTF_8), publicKey(keys)));
    }

    @Test public void refusesOtherPathsTargetsAndSizes() throws Exception {
        for (var release : new JSONObject[]{
            release().put("target", "windows-x86_64"), release().put("artifact", "releases/0.1.0/android-arm64/Lyssna.apk"),
            release().put("artifact", "https://example.com/Lyssna.apk"), release().put("version", "0.2"), release().put("size", 0),
            release().put("size", 1L << 40), release().put("sha256", "nope"),
            release().put("images", new JSONObject().put("../other.webp", "b".repeat(64)))}) {
            assertThrows(release.toString(), IOException.class, () -> UpdateManifest.read(envelope(release, keys), publicKey(keys)));
        }
    }

    @Test public void comparesVersionsByNumber() throws Exception {
        var update = UpdateManifest.read(envelope(release().put("version", "0.10.0")
            .put("artifact", "releases/0.10.0/android-arm64/Lyssna.apk"), keys), publicKey(keys));
        assertTrue(update.newerThan("0.9.9"));
        assertFalse(update.newerThan("0.10.0"));
        assertFalse(update.newerThan("1.0.0"));
    }

    @Test public void agreesWithTheJdkOnSignatures() throws Exception {
        var random = new Random(7);
        for (int round = 0; round < 20; round++) {
            var pair = keys();
            byte[] message = new byte[random.nextInt(300)];
            random.nextBytes(message);
            byte[] signature = sign(pair, message);
            byte[] key = Base64.getDecoder().decode(publicKey(pair));
            assertTrue(Ed25519.verify(key, message, signature));
            byte[] broken = signature.clone();
            broken[random.nextInt(64)] ^= (byte) (1 << random.nextInt(8));
            assertFalse(Ed25519.verify(key, message, broken));
            assertFalse(Ed25519.verify(key, Arrays.copyOf(message, message.length + 1), signature));
        }
    }

    private static JSONObject release() throws Exception {
        return new JSONObject().put("version", "0.2.0").put("target", "android-arm64").put("size", 6)
            .put("artifact", "releases/0.2.0/android-arm64/Lyssna.apk").put("sha256", "a".repeat(64)).put("notes", "- One thing");
    }

    private static byte[] envelope(JSONObject release, KeyPair keys) throws Exception {
        byte[] payload = release.toString().getBytes(StandardCharsets.UTF_8);
        return new JSONObject().put("payload", Base64.getEncoder().encodeToString(payload))
            .put("signature", Base64.getEncoder().encodeToString(sign(keys, payload))).toString().getBytes(StandardCharsets.UTF_8);
    }

    private static KeyPair keys() {
        try {
            return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        } catch (Exception error) {
            throw new AssertionError(error);
        }
    }

    private static String publicKey(KeyPair keys) {
        byte[] encoded = keys.getPublic().getEncoded();
        return Base64.getEncoder().encodeToString(Arrays.copyOfRange(encoded, encoded.length - 32, encoded.length));
    }

    private static byte[] sign(KeyPair keys, byte[] message) throws Exception {
        var signature = Signature.getInstance("Ed25519");
        signature.initSign(keys.getPrivate());
        signature.update(message);
        return signature.sign();
    }
}
