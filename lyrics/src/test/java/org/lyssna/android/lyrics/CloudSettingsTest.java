package org.lyssna.android.lyrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;

public final class CloudSettingsTest {
    /** Stands in for the API, refusing the setting named in {@link #refuses}. */
    private static final class Account implements CloudSettings.Caller {
        JSONObject settings = new JSONObject();
        long rev;
        String refuses;
        final ArrayList<String> asked = new ArrayList<>();

        @Override public LyssnaSession.Answer call(String method, String path, JSONObject body, String etag)
            throws IOException {
            asked.add(method);
            try {
                if (method.equals("PATCH")) {
                    if (refuses != null && body.has(refuses)) {
                        throw new LyssnaSession.RefusedException(new LyssnaSession.Answer(422,
                            json("{'error':'bad_setting','message':'" + refuses + ": out of range'}"), ""));
                    }
                    settings = SettingsSync.patched(settings, body);
                    rev++;
                } else if (("tag" + rev).equals(etag)) {
                    return new LyssnaSession.Answer(304, new JSONObject(), etag);
                }
                return new LyssnaSession.Answer(200, new JSONObject().put("settings", new JSONObject(settings.toString()))
                    .put("rev", rev), "tag" + rev);
            } catch (JSONException error) {
                throw new IOException(error);
            }
        }
    }

    private static JSONObject json(String text) throws JSONException {
        return new JSONObject(text.replace('\'', '"'));
    }

    private static void same(String expected, JSONObject actual) throws JSONException {
        assertTrue(actual.toString(), SettingsSync.same(json(expected), actual));
    }

    private JSONObject saved = new JSONObject();
    private CloudSettings.Synced last;

    private void sync(Account account) throws Exception {
        sync(account, null);
    }

    private void sync(Account account, CloudSettings.Choice choice) throws Exception {
        CloudSettings exchange = CloudSettings.exchange(account, last, saved, choice);
        assertFalse(exchange.undecided);
        saved = exchange.applied(saved);
        last = CloudSettings.Synced.read(new JSONObject(exchange.synced(saved).json().toString()));
    }

    @Test
    public void startsAnEmptyAccountWithThisDevicesSettings() throws Exception {
        var account = new Account();
        saved = json("{'romanized':true,'canvas_expand':false,'lyrics_visualiser_opacity':0,'lyrics_section_headings':false}");
        sync(account);
        same("{'romanized':true,'lyrics_visualiser_opacity':5,'lyrics_section_display':'colors'}", account.settings);
        same("{'romanized':true,'canvas_expand':false,'lyrics_visualiser_opacity':0,'lyrics_section_headings':false}", saved);
    }

    @Test
    public void asksBeforeReplacingEitherSide() throws Exception {
        var account = new Account();
        account.settings = json("{'romanized':false,'theme':'dark','lyric_size':50}");
        account.rev = 4;
        saved = json("{'romanized':true}");
        CloudSettings asked = CloudSettings.exchange(account, null, saved, null);
        assertTrue(asked.undecided);
        assertEquals(4, asked.rev());
        assertTrue(CloudSettings.exchange(account, null, saved,
            new CloudSettings.Choice(CloudSettings.Source.CLOUD, 3)).undecided);

        sync(account, new CloudSettings.Choice(CloudSettings.Source.DEVICE, 4));
        same("{'romanized':true,'theme':'dark','lyric_size':50}", account.settings);
        same("{'romanized':true,'lyric_size':50}", saved);
    }

    @Test
    public void takesTheAccountsSettingsWhenChosen() throws Exception {
        var account = new Account();
        account.settings = json("{'romanized':false,'theme':'dark','lyrics_section_display':'off'}");
        account.rev = 4;
        saved = json("{'romanized':true,'lyrics_minimal':true}");
        sync(account, new CloudSettings.Choice(CloudSettings.Source.CLOUD, 4));
        same("{'romanized':false,'lyrics_minimal':true,'lyrics_sections':false,'lyrics_section_headings':false}", saved);
        assertEquals(java.util.List.of("GET"), account.asked);
    }

    @Test
    public void sendsOnlyWhatChanged() throws Exception {
        var account = new Account();
        saved = json("{'lyrics_early_scroll_ms':1000,'lyric_song_offsets':{'spotify:track:a':100,'spotify:track:b':200}}");
        sync(account);
        account.settings.put("lyrics_background", "artist");
        account.rev++;
        saved = SettingsSync.patched(saved, json("{'romanized':true,'lyric_song_offsets':{'spotify:track:a':null}}"));
        sync(account);
        same("{'lyrics_early_scroll_ms':800,'lyrics_background':'artist','romanized':true,"
            + "'lyric_song_offsets':{'spotify:track:b':200}}", account.settings);
        same("{'lyrics_early_scroll_ms':1000,'lyrics_background':'artist','romanized':true,"
            + "'lyric_song_offsets':{'spotify:track:b':200}}", saved);
        account.asked.clear();
        sync(account);
        assertEquals(java.util.List.of("GET"), account.asked);
    }

    @Test
    public void dropsSongDelaysRemovedOnAnotherDevice() throws Exception {
        var account = new Account();
        saved = json("{'romanized':true,'lyric_song_offsets':{'spotify:track:a':100,'spotify:track:b':200}}");
        sync(account);
        account.settings.getJSONObject("lyric_song_offsets").remove("spotify:track:a");
        account.settings.remove("romanized");
        account.rev++;
        sync(account);
        same("{'romanized':true,'lyric_song_offsets':{'spotify:track:b':200}}", saved);
    }

    @Test
    public void keepsEverythingWhenTheAccountsCopyIsDeleted() throws Exception {
        var account = new Account();
        saved = json("{'romanized':true,'lyric_song_offsets':{'spotify:track:a':100}}");
        sync(account);
        account.settings = new JSONObject();
        account.rev = 0;
        sync(account);
        same("{'romanized':true,'lyric_song_offsets':{'spotify:track:a':100}}", saved);
    }

    @Test
    public void keepsARefusedValueHere() throws Exception {
        var account = new Account();
        saved = json("{'romanized':true,'lyric_font':'serif'}");
        sync(account);
        account.refuses = "lyric_font";
        saved = json("{'romanized':false,'lyric_font':'a very long name'}");
        sync(account);
        same("{'romanized':false,'lyric_font':'serif'}", account.settings);
        same("{'romanized':false,'lyric_font':'a very long name'}", saved);
        sync(account);
        same("{'romanized':false,'lyric_font':'a very long name'}", saved);
    }

    @Test
    public void keepsSourcesOnlyOtherAppsHave() throws Exception {
        var account = new Account();
        account.settings = json("{'lyrics_source_order':['unison','lyssna','apple','lrcred','spotify']}");
        account.rev = 1;
        sync(account, new CloudSettings.Choice(CloudSettings.Source.CLOUD, 1));
        saved.put("lyrics_source_order", json("{'a':['apple','lyssna','lrcred','spotify']}").getJSONArray("a"));
        sync(account);
        same("{'lyrics_source_order':['apple','lyssna','lrcred','spotify','unison']}", account.settings);
    }

    @Test
    public void sendsAChangeMadeDuringAnExchange() throws Exception {
        var account = new Account();
        saved = json("{'romanized':true}");
        sync(account);
        account.settings.put("lyrics_minimal", true);
        account.rev++;
        CloudSettings exchange = CloudSettings.exchange(account, last, saved, null);
        saved.put("lyrics_minimal", false);
        assertTrue(exchange.outdated(saved));
        last = exchange.halfway();
        sync(account);
        same("{'romanized':true,'lyrics_minimal':false}", account.settings);
        same("{'romanized':true,'lyrics_minimal':false}", saved);
    }

    @Test
    public void passesOnOtherRefusals() {
        CloudSettings.Caller banned = (method, path, body, etag) -> {
            throw new LyssnaSession.RefusedException(new LyssnaSession.Answer(403, new JSONObject(), ""));
        };
        assertThrows(LyssnaSession.RefusedException.class, () -> CloudSettings.exchange(banned, null, saved, null));
    }
}
