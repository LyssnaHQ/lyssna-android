package org.lyssna.android.lyrics;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** A signed Lyssna for Android release, in the same envelope the desktop app's releases use. */
record UpdateManifest(String version, String spotify, String artifact, String sha256, long size, String notes,
                      Map<String, String> images) {
    static final String TARGET = "android-arm64";
    static final String CHANNEL = "channels/stable/lyssna-android-arm64.json";
    static final int MAX_ENVELOPE = 65_536;
    private static final long MAX_SIZE = 512L * 1024 * 1024;
    private static final Pattern VERSION = Pattern.compile("\\d{1,6}\\.\\d{1,6}\\.\\d{1,6}");
    private static final Pattern SPOTIFY = Pattern.compile("[0-9.]{1,32}");
    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern IMAGE = Pattern.compile("notes-\\d{1,2}\\.webp");

    static UpdateManifest read(byte[] envelope, String publicKey) throws IOException {
        if (envelope.length > MAX_ENVELOPE) throw new IOException("The update manifest is too large");
        try {
            var signed = new JSONObject(new String(envelope, StandardCharsets.UTF_8));
            byte[] payload = Base64.getDecoder().decode(signed.getString("payload"));
            byte[] signature = Base64.getDecoder().decode(signed.getString("signature"));
            if (!Ed25519.verify(Base64.getDecoder().decode(publicKey.trim()), payload, signature)) {
                throw new IOException("The update is not signed by Lyssna");
            }
            var release = new JSONObject(new String(payload, StandardCharsets.UTF_8));
            var images = new TreeMap<String, String>();
            JSONObject listed = release.optJSONObject("images");
            if (listed != null) {
                for (var names = listed.keys(); names.hasNext(); ) {
                    String name = names.next();
                    images.put(name, listed.getString(name));
                }
            }
            var manifest = new UpdateManifest(release.getString("version"), release.optString("spotify", ""),
                release.getString("artifact"), release.getString("sha256").toLowerCase(java.util.Locale.ROOT), release.getLong("size"),
                release.optString("notes", ""), images);
            if (!TARGET.equals(release.getString("target")) || !manifest.valid()) throw new IOException("The update manifest is invalid");
            return manifest;
        } catch (JSONException | IllegalArgumentException error) {
            throw new IOException("The update manifest is invalid", error);
        }
    }

    private boolean valid() {
        return VERSION.matcher(version).matches() && (spotify.isEmpty() || SPOTIFY.matcher(spotify).matches())
            && artifact.equals("releases/" + version + "/" + TARGET + "/Lyssna.apk")
            && HASH.matcher(sha256).matches() && size > 0 && size <= MAX_SIZE
            && images.entrySet().stream().allMatch(image -> IMAGE.matcher(image.getKey()).matches() && HASH.matcher(image.getValue()).matches());
    }

    boolean newerThan(String current) {
        String[] left = version.split("\\.");
        String[] right = current.split("\\.");
        for (int i = 0; i < 3; i++) {
            int order = Integer.compare(Integer.parseInt(left[i]), Integer.parseInt(right[i]));
            if (order != 0) return order > 0;
        }
        return false;
    }

    String imagePath(String name) {
        return "releases/" + version + "/" + TARGET + "/" + name;
    }
}
