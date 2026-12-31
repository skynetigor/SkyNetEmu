package com.winlator.cmod.contents;

import android.content.Context;
import android.net.Uri;

import androidx.preference.PreferenceManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Adrenotools drivers listed in the remote contents.json as entries of type "RendererDriver". */
public final class RemoteDriverCatalog {
    private RemoteDriverCatalog() {}

    private static final String TYPE_NAME = "RendererDriver";
    private static final Pattern GITHUB_REPO = Pattern.compile("^https://github\\.com/([^/]+/[^/]+)/");

    public static final class Entry {
        public final String id;
        public final String repository;
        public final String name;
        public final String url;
        /** "stable", "prerelease" or null. */
        public final String channel;
        /** What the registry says the driver is for: models ("840") or generations ("8xx") of the family; empty when the entry is untagged. */
        public final List<String> gpus;
        /** The GPU family the entry is for ("adreno" when it does not say). */
        public final String family;

        Entry(String id, String repository, String name, String url, String channel, List<String> gpus, String family) {
            this.id = id;
            this.repository = repository;
            this.name = name;
            this.url = url;
            this.channel = channel;
            this.gpus = gpus;
            this.family = family;
        }

        public DriverTags tags() {
            return new DriverTags(gpus, family);
        }
    }

    /** Downloads the registry and returns its drivers in registry order. Blocking; call off the main thread. */
    public static List<Entry> load(Context context) {
        ArrayList<Entry> result = new ArrayList<>();
        String registryUrl = PreferenceManager.getDefaultSharedPreferences(context)
                .getString("downloadable_contents_url", ContentsManager.REMOTE_PROFILES);
        try (Response response = new OkHttpClient().newCall(new Request.Builder().url(registryUrl).build()).execute()) {
            if (!response.isSuccessful() || response.body() == null) return result;
            JSONArray entries = new JSONArray(response.body().string());
            for (int i = 0; i < entries.length(); i++) {
                JSONObject object = entries.optJSONObject(i);
                if (object == null || !TYPE_NAME.equalsIgnoreCase(object.optString("type"))) continue;
                String url = object.optString("remoteUrl", "");
                if (url.isEmpty()) continue;
                String verName = object.optString("verName", "");
                String name = object.optString("name", "").trim();
                if (name.isEmpty()) name = verName;
                if (name.isEmpty()) continue;
                String source = object.optString("source", "");
                if (source.isEmpty()) {
                    Matcher m = GITHUB_REPO.matcher(url);
                    source = m.find() ? m.group(1) : "";
                }
                ArrayList<String> gpus = new ArrayList<>();
                JSONArray models = object.optJSONArray("gpus");
                for (int g = 0; models != null && g < models.length(); g++) {
                    String model = models.optString(g, "").trim();
                    if (!model.isEmpty()) gpus.add(model);
                }
                String family = object.optString("family", "").trim();
                result.add(new Entry(object.optString("id", url), source, name, url,
                        ContentsManager.normalizeChannel(object.optString("channel", "")), gpus, family.isEmpty() ? "adreno" : family));
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    /**
     * {@code remote} with the bundled catalog's drivers for a GPU that has no Turnip build (Mali, Xclipse) where the registry does not list them: they can
     * be chosen without the network and before the online list has them.
     */
    public static List<Entry> withCatalog(Context context, List<Entry> remote) {
        List<Entry> result = new ArrayList<>(remote);
        for (RendererDriverCatalog.Entry driver : RendererDriverCatalog.otherGpuEntries(context)) {
            if (result.stream().anyMatch(entry -> entry.url.equals(driver.url))) continue;
            Matcher m = GITHUB_REPO.matcher(driver.url);
            List<String> gpus = new ArrayList<>();
            String family = "";
            for (String key : driver.gpus) {
                int dash = key.indexOf('-');
                if (dash > 0) family = key.substring(0, dash);
                gpus.add(key.substring(dash + 1));
            }
            result.add(new Entry(driver.url, m.find() ? m.group(1) : "", driver.id, driver.url, null, gpus, family.isEmpty() ? "adreno" : family));
        }
        return result;
    }

    public static String install(Context context, String url) {
        String sha256 = null;
        for (RendererDriverCatalog.Entry driver : RendererDriverCatalog.otherGpuEntries(context)) if (driver.url.equals(url)) sha256 = driver.sha256;
        return install(context, url, sha256);
    }

    /** A driver of the bundled catalog is checked against its pinned archive before any file is imported. */
    public static synchronized String install(Context context, String url, String expectedSha256) {
        File archive = new File(context.getCacheDir(), "winz-driver-" + System.nanoTime() + ".zip");
        try (Response response = new OkHttpClient().newCall(new Request.Builder().url(url).build()).execute()) {
            if (!response.isSuccessful() || response.body() == null) return "";
            try (InputStream input = response.body().byteStream(); FileOutputStream output = new FileOutputStream(archive)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
            }
            return importArchive(context, archive, url, expectedSha256);
        } catch (Exception ignored) {
            return "";
        } finally {
            archive.delete();
        }
    }

    /** Checks the exact downloaded bytes before the shared importer can extract them. */
    static String importArchive(Context context, File archive, String sourceUrl, String expectedSha256) throws Exception {
        if (expectedSha256 != null) {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            try (InputStream input = new java.io.FileInputStream(archive)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = input.read(buffer)) != -1) digest.update(buffer, 0, read);
            }
            StringBuilder actual = new StringBuilder();
            for (byte value : digest.digest()) actual.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
            if (!actual.toString().equalsIgnoreCase(expectedSha256)) return "";
        }
        AdrenotoolsManager manager = new AdrenotoolsManager(context);
        String installedId = manager.installDriver(Uri.fromFile(archive));
        if (installedId != null && !installedId.isEmpty()) manager.setDriverSourceUrl(installedId, sourceUrl);
        return installedId;
    }
}
