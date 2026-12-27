package org.lyssna.android.lyrics;

import android.app.Activity;
import android.app.Application;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

/** Android creates this before Spotify's first screen. It holds no data. */
public final class LyssnaStartup extends ContentProvider {
    @Override public boolean onCreate() {
        if (!(getContext().getApplicationContext() instanceof Application app)) return false;
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(Activity activity) {
                if (activity.getClass().getName().equals(LyssnaUpdates.HOME)) LyricsWindow.watchHome(activity);
                LyssnaUpdates.resumed(activity);
                LyssnaAccount.resumed(activity);
                LoginGuide.resumed(activity);
            }

            @Override public void onActivityPaused(Activity activity) {
                LyssnaUpdates.paused(activity);
                LyssnaAccount.paused();
            }

            @Override public void onActivityDestroyed(Activity activity) {
                UpdateBanner.forget(activity);
                UpdateSheet.forget(activity);
                LoginGuide.forget(activity);
                CanvasExpansion.forget(activity);
                LyricsWindow.forget(activity);
                LyssnaPreferences.forget(activity);
            }

            @Override public void onActivityCreated(Activity activity, Bundle state) { }
            @Override public void onActivityStarted(Activity activity) { }
            @Override public void onActivityStopped(Activity activity) { }
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
        });
        return true;
    }

    @Override public Cursor query(Uri uri, String[] columns, String where, String[] values, String order) {
        return null;
    }

    @Override public String getType(Uri uri) {
        return null;
    }

    @Override public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override public int delete(Uri uri, String where, String[] values) {
        return 0;
    }

    @Override public int update(Uri uri, ContentValues values, String where, String[] arguments) {
        return 0;
    }
}
