package org.lyssna.android.lyrics;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/** One exchange of settings with the listener's account. */
public final class CloudSettings {
    private static final String PATH = "/v1/me/settings";
    private static final Pattern REFUSED = Pattern.compile("^([a-z_]+)[.:\\[]");

    public interface Caller {
        LyssnaSession.Answer call(String method, String path, JSONObject body, String etag) throws IOException;
    }

    /** What both sides had after their last exchange. */
    public record Synced(long rev, String etag, JSONObject cloud, JSONObject local) {
        public JSONObject json() throws JSONException {
            return new JSONObject().put("rev", rev).put("etag", etag).put("cloud", cloud).put("local", local);
        }

        public static Synced read(JSONObject json) throws JSONException {
            return new Synced(json.getLong("rev"), json.optString("etag"), json.getJSONObject("cloud"),
                json.getJSONObject("local"));
        }
    }

    public enum Source { CLOUD, DEVICE }

    /** The listener's choice for a first exchange, made when the account's settings were at {@code rev}. */
    public record Choice(Source source, long rev) {}

    private record Cloud(long rev, String etag, JSONObject settings) {}

    private final Synced last;
    private final Cloud cloud;
    private final Set<String> refused;
    private final JSONObject sent;
    /** The account already has settings, so the listener chooses before anything changes. */
    public final boolean undecided;

    private CloudSettings(Synced last, Cloud cloud, Set<String> refused, JSONObject sent, boolean undecided) {
        this.last = last;
        this.cloud = cloud;
        this.refused = refused;
        this.sent = sent;
        this.undecided = undecided;
    }

    /** Sends what changed here and fetches what the account has. Call from a worker thread. */
    public static CloudSettings exchange(Caller account, Synced last, JSONObject saved, Choice choice)
        throws IOException, JSONException {
        JSONObject now = SettingsSync.shared(saved);
        Cloud cloud = null;
        JSONObject patch;
        if (last == null) {
            cloud = read(account.call("GET", PATH, null, null));
            if (cloud.rev() != 0 && (choice == null || choice.rev() != cloud.rev())) {
                return new CloudSettings(null, cloud, Set.of(), now, true);
            }
            patch = cloud.rev() == 0 || choice.source() == Source.DEVICE
                ? SettingsSync.changes(new JSONObject(), now) : new JSONObject();
            last = new Synced(0, "", new JSONObject(), now);
            SettingsSync.keepUnknownSources(patch, cloud.settings());
        } else {
            patch = SettingsSync.changes(last.local(), now);
            SettingsSync.keepUnknownSources(patch, last.cloud());
        }
        var refused = new HashSet<String>();
        // One refused value fails the whole change, so it is left out and stays on this device.
        while (patch.length() > 0) {
            try {
                cloud = read(account.call("PATCH", PATH, patch, null));
                break;
            } catch (LyssnaSession.RefusedException error) {
                var name = REFUSED.matcher(error.answer.message());
                if (!"bad_setting".equals(error.answer.code()) || !name.find() || !patch.has(name.group(1))) throw error;
                patch.remove(name.group(1));
                refused.add(name.group(1));
            }
        }
        if (cloud == null) {
            LyssnaSession.Answer answer = account.call("GET", PATH, null, last.etag());
            cloud = answer.status() == 304 ? new Cloud(last.rev(), last.etag(), last.cloud()) : read(answer);
        }
        return new CloudSettings(last, cloud, refused, now, false);
    }

    /** The account's revision, which a {@link Choice} names. */
    public long rev() {
        return cloud.rev();
    }

    /** Whether settings changed here during the exchange. They go up before anything is taken. */
    public boolean outdated(JSONObject saved) throws JSONException {
        return !SettingsSync.same(sent, SettingsSync.shared(saved));
    }

    /** The saved settings with the account's over them. */
    public JSONObject applied(JSONObject saved) throws JSONException {
        if (cloud.rev() == 0) return saved;
        JSONObject theirs = SettingsSync.supported(cloud.settings());
        JSONObject before = SettingsSync.startedAgain(last.cloud(), theirs) ? new JSONObject() : last.cloud();
        for (String name : refused) theirs.remove(name);
        // A value refused earlier differs from the account's without either side having changed.
        SettingsSync.removeSame(theirs, last.cloud());
        return SettingsSync.applied(saved, SettingsSync.merged(sent, before, theirs));
    }

    /** What to remember, given the settings now saved here. */
    public Synced synced(JSONObject saved) throws JSONException {
        return new Synced(cloud.rev(), cloud.etag(), SettingsSync.supported(cloud.settings()), SettingsSync.shared(saved));
    }

    /** What to remember when {@link #outdated}: only that this much has been sent. */
    public Synced halfway() {
        return new Synced(last.rev(), "", last.cloud(), sent);
    }

    private static Cloud read(LyssnaSession.Answer answer) throws IOException {
        JSONObject settings = answer.body().optJSONObject("settings");
        long rev = answer.body().optLong("rev", -1);
        if (settings == null || rev < 0) throw new IOException("Lyssna returned invalid settings");
        return new Cloud(rev, answer.etag(), settings);
    }
}
