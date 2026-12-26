import com.reandroid.apk.ApkModule;
import com.reandroid.archive.ByteInputSource;
import com.reandroid.arsc.chunk.xml.ResXmlElement;
import com.reandroid.arsc.value.ValueType;

import org.jf.dexlib2.Opcode;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.builder.MutableMethodImplementation;
import org.jf.dexlib2.builder.instruction.BuilderInstruction10x;
import org.jf.dexlib2.builder.instruction.BuilderInstruction11n;
import org.jf.dexlib2.builder.instruction.BuilderInstruction11x;
import org.jf.dexlib2.builder.instruction.BuilderInstruction21c;
import org.jf.dexlib2.builder.instruction.BuilderInstruction21t;
import org.jf.dexlib2.builder.instruction.BuilderInstruction3rc;
import org.jf.dexlib2.builder.instruction.BuilderInstruction51l;
import org.jf.dexlib2.builder.instruction.BuilderInstruction35c;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.dexbacked.instruction.DexBackedInstruction;
import org.jf.dexlib2.iface.ClassDef;
import org.jf.dexlib2.iface.Method;
import org.jf.dexlib2.iface.instruction.FiveRegisterInstruction;
import org.jf.dexlib2.iface.instruction.OneRegisterInstruction;
import org.jf.dexlib2.iface.instruction.ReferenceInstruction;
import org.jf.dexlib2.iface.instruction.WideLiteralInstruction;
import org.jf.dexlib2.iface.instruction.RegisterRangeInstruction;
import org.jf.dexlib2.iface.reference.MethodReference;
import org.jf.dexlib2.immutable.ImmutableClassDef;
import org.jf.dexlib2.immutable.ImmutableMethod;
import org.jf.dexlib2.immutable.reference.ImmutableMethodReference;
import org.jf.dexlib2.immutable.reference.ImmutableTypeReference;
import org.jf.dexlib2.writer.io.MemoryDataStore;
import org.jf.dexlib2.writer.pool.DexPool;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.zip.Adler32;

/** Packages Lyssna into the supported Android host build. */
final class PackageLyssna {
    private static final int HOST_VERSION_CODE = 148916405;
    private static final String HOST_PACKAGE = "com.spotify.music";
    private static final String LYSSNA_PACKAGE = "org.lyssna.android";
    private static final String MEDIA_SESSION = "Landroid/media/session/MediaSession;";
    private static final String NPV_CARD = "Lp/kdt1;->a(Lp/tkh0;Lp/j8y;Lp/j8y;Lp/j8y;Lp/j8y;Lp/j8y;Lp/tzo0;Lp/j8y;Lp/bn50;Lp/lvk;I)V";
    private static final String READ_STRING = "Lp/z50;->h(Lp/pw50;IILp/pw50;Z)Ljava/lang/String;";
    private static final String NPV_CARD_HEADER = "Lp/idt1;->b(Lp/j8y;Lp/j8y;Ljava/lang/String;Lkotlin/jvm/functions/Function0;ZZZZLjava/lang/String;Lp/tzo0;Lp/j8y;Lp/lvk;II)V";
    private static final String FULLSCREEN_ACTIVITY = "com.spotify.lyrics.fullscreenview.page.LyricsFullscreenPageActivity";
    private static final String FULLSCREEN_CREATE = "L" + FULLSCREEN_ACTIVITY.replace('.', '/') + ";->onCreate(Landroid/os/Bundle;)V";
    private static final String SET_COMPOSE_CONTENT = "Lp/ssi;->a(Lp/rsi;Lp/tui;)V";
    private static final String NPV_TEASER = "Lp/vch0;->a1(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;";
    private static final String CANVAS_BIND = "Lp/x3e;->N(Lcom/spotify/player/model/ContextTrack;)V";
    private static final String SET_VIDEO_SURFACE = "Lp/d6b;->d(Lcom/spotify/betamax/player/VideoSurfaceView;)V";
    private static final String EMBEDDED_PAGE = "Lp/l0f0;->invoke(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;";
    private static final String EMBEDDED_PAGE_ROUTE = "Lp/uph0;";
    private static final String HAS_LYRICS = "Lp/anh0;->a(Lcom/spotify/player/model/ContextTrack;)Z";
    private static final String SCROLL_CARD_FETCH = "Lp/hff0;->apply(Ljava/lang/Object;)Ljava/lang/Object;";
    private static final String HOST_LYRICS_FETCH = "Lp/xth0;->d(Ljava/lang/String;Ljava/lang/String;Lp/cnh0;Ljava/lang/String;)Lio/reactivex/rxjava3/core/Single;";
    private static final String SCROLL_CARD_LIST = "Lp/j8e0;->apply(Ljava/lang/Object;)Ljava/lang/Object;";
    private static final String SCROLL_SECTIONS = "Lcom/spotify/scrollsita/v1/NpvScrollStructure;->p()Lp/p0b0;";
    private static final String NPV_LYRICS_STATE = "Lp/pc40;->apply(Ljava/lang/Object;)Ljava/lang/Object;";
    private static final String LYRICS_ABSENT = "Lp/jkh0;->a:Lp/jkh0;";
    private static final String NPV_CARD_LOADER = "Lp/s6g0;->a(Lp/gk40;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Lp/fnn;)Ljava/lang/Object;";
    private static final String NPV_CARD_ABSENT = "Lp/k6g0;->a:Lp/k6g0;";
    private static final String NPV_CARD_ERROR_LOG = "Error loading lyrics from NPV element";
    private static final String ARTIST_CARD_BIND = "Lp/qzs;->f(Ljava/lang/Object;)V";
    private static final String ARTIST_CARD_VIEWS = "Lp/aiv;->e(Ljava/lang/Object;)V";
    private static final String ARTIST_CARD_PHOTO = "Lp/cmp;->u(Ljava/lang/Object;)V";
    private static final long ARTIST_PHOTO_WIDE = 0x3fe570a3d70a3d71L;
    private static final long ARTIST_PHOTO_TALL = 0x3fe8000000000000L;
    private static final String ARTIST_CARD_MODEL = "Lp/ug;->b(Ljava/lang/Object;Lp/mby;)V";
    private static final String FORMAT_COUNT = "Landroid/icu/text/NumberFormat;->format(J)Ljava/lang/String;";
    private static final String ARTIST_CARD = "Lorg/lyssna/android/lyrics/ArtistCard;";
    private static final String ELEMENT_RENDERER = "Lp/ecy;->c(Lp/sra;Ljava/lang/Object;Lp/tzo0;Lp/nhf1;Lp/lvk;II)V";
    private static final String PLAYER_STATE = "Lcom/spotify/player/model/PlayerState;";
    private static final String LYRICS_STATE_MAPPER = "Lp/kq0;";
    private static final String NOW_PLAYING_LYRICS = "Lp/s6g0;";
    private static final String SIDE_MENU = "Lp/q5c1;-><init>(Lp/ct90;Lp/p950;Lp/y6c1;Lp/zgo0;Lp/dpr;Ljava/util/List;)V";
    private static final String FOLLOW_LINK = "Lp/crs1;->k(Lp/ukq0;Ljava/lang/String;Lp/h9y;Landroid/os/Bundle;)V";
    private static final String EMAIL_LAYOUT = "Lp/j6t1;->b(Lp/hwb;Lp/bn50;ILp/g0a0;Lp/bn50;Lp/s2i1;Lp/tzo0;ZZLkotlin/jvm/functions/Function0;Lkotlin/jvm/functions/Function0;Lp/ara0;Lp/jrv0;ZLp/s2i1;Lp/bn50;Lp/bn50;Lp/lvk;II)V";
    private static final String LOGIN_FEATURES = "Lp/e5h0;";
    private static final String EMAIL_SCREEN = "Lp/kub;";
    private static final String NATIVE_EMAIL_LOGIN = "Lp/v6h0;";
    private static final String WEB_LOGIN = "Lp/d7h0;";
    private static final Set<String> LYRICS_SERVICES = Set.of("Lp/lkg0;->s(Lp/ko61;)Lp/ymh0;", "Lp/lkg0;->u(Lp/ko61;)Lp/yzh0;");
    private static final String MENU = "Lorg/lyssna/android/lyrics/LyssnaMenu;";
    private static final String LOGIN_GUIDE = "Lorg/lyssna/android/lyrics/LoginGuide;";
    private static final String ADDON = "Lorg/lyssna/android/lyrics/InAppLyrics;";
    private static final String SETTINGS_ACTIVITY = "org.lyssna.android.lyrics.LyssnaSettingsActivity";
    private static final String STARTUP = "org.lyssna.android.lyrics.LyssnaStartup";
    private static final Map<String, String> STRINGS = new TreeMap<>(Map.of(
        "lyssna_instrumental", "Instrumental",
        "lyssna_settings", "Lyssna Settings",
        "lyssna_check", "Check for updates",
        "lyssna_checking", "Checking for updates…",
        "lyssna_check_failed", "Couldn’t check for updates",
        "lyssna_current", "Lyssna is up to date",
        "lyssna_update", "Update Lyssna"));
    private static final String ICON = "res/drawable-nodpi/lyssna_mark.png";
    private static final Pattern SIGNATURE_FILE = Pattern.compile("META-INF/(?:MANIFEST\\.MF|[^/]+\\.(?:SF|RSA|DSA|EC))");

    public static void main(String[] args) throws Exception {
        if (args.length != 7) {
            throw new IllegalArgumentException("Expected an APK, output APK, icon, license, R.java, payload DEX and web assets");
        }
        var apk = ApkModule.loadApkFile(Path.of(args[0]).toFile());
        try {
            var manifest = apk.getAndroidManifest();
            if (!"com.spotify.music".equals(manifest.getPackageName()) || manifest.getVersionCode() != HOST_VERSION_CODE) {
                throw new IOException("Expected the Spotify 9.2.4.2659 Android build");
            }

            String fields = brand(apk, Path.of(args[2]), Path.of(args[3]));
            Files.writeString(Path.of(args[4]), """
                package org.lyssna.android.lyrics;

                public final class R {
                    public static final class string {
                %s
                    }
                }
                """.formatted(fields));

            // The second pass receives the compiled lyrics module and the resource fields.
            var payload = Path.of(args[5]);
            if (!Files.isRegularFile(payload)) return;

            if (useWebLogin(apk, "classes2.dex") != 1 || useWebLogin(apk, "classes12.dex") != 2 || useWebLogin(apk, "classes9.dex") != 2) {
                throw new IOException("The host login differs from the supported Spotify build");
            }
            var patched = new DexPool(Opcodes.forApi(30));
            int playback = patchDex(apk, "classes.dex", patched) + patchDex(apk, "classes3.dex", patched);
            int mapperAndCard = patchDex(apk, "classes4.dex", patched);
            int cardList = patchDex(apk, "classes5.dex", patched);
            int canvas = patchDex(apk, "classes6.dex", patched);
            int artistCard = patchDex(apk, "classes7.dex", patched);
            int embeddedAndGate = patchDex(apk, "classes8.dex", patched);
            int fullscreenAndLoader = patchDex(apk, "classes9.dex", patched);
            int npvState = patchDex(apk, "classes10.dex", patched);
            int artistPhotoAndLinks = patchDex(apk, "classes11.dex", patched);
            if (playback != 5 || mapperAndCard != 8 || cardList != 2 || canvas != 1 || embeddedAndGate != 3 || fullscreenAndLoader != 7 || npvState != 1 || artistCard != 1 || artistPhotoAndLinks != 3
                || apk.getInputSource("classes15.dex") != null
                || apk.getInputSource("classes16.dex") != null) {
                throw new IOException("The host DEX layout differs from the supported Spotify build");
            }
            addDex(apk, "classes15.dex", patched);
            addFile(apk, "classes16.dex", Files.readAllBytes(payload));
            addWebAssets(apk, Path.of(args[6]));

            apk.setApkSignatureBlock(null);
            for (var source : apk.getInputSources()) {
                if (SIGNATURE_FILE.matcher(source.getAlias().toUpperCase(Locale.ROOT)).matches()) {
                    apk.removeInputSource(source.getAlias());
                }
            }
            apk.writeApk(Path.of(args[1]).toFile());
        } finally {
            apk.close();
        }
    }

    /** Returns the Java fields for the added strings. */
    private static String brand(ApkModule apk, Path icon, Path license) throws IOException {
        var manifest = apk.getAndroidManifest();
        var table = apk.getTableBlock();
        var appPackage = table.pickOne(0x7f);
        var mark = appPackage.getOrCreate("nodpi", "drawable", "lyssna_mark");
        mark.setValueAsString(ICON);
        var fields = new StringBuilder();
        STRINGS.forEach((name, text) -> {
            var label = appPackage.getOrCreate("", "string", name);
            label.setValueAsString(text);
            fields.append("public static int %s = 0x%08x;\n".formatted(name, label.getResourceId()));
        });
        renameStringResource(table, 0x7f1223c6, LYSSNA_PACKAGE + ".partnerai");
        renameStringResource(table, 0x7f121b3e, LYSSNA_PACKAGE + ".mediaapi");
        table.refreshFull();

        replaceSplashIcon(apk, mark.getResourceId());

        manifest.setPackageName(LYSSNA_PACKAGE);
        manifest.setMinSdkVersion(30);
        renamePermissionsAndAuthorities(manifest.getManifestElement());
        var application = manifest.getApplicationElement();
        applyBrand(application, mark.getResourceId());
        for (var elementName : List.of("activity", "activity-alias")) {
            var components = application.getElements(elementName);
            while (components.hasNext()) {
                var component = (ResXmlElement) components.next();
                var name = component.searchAttributeByResourceId(0x01010003);
                if (isLauncher(component) || (name != null && "com.spotify.music.SpotifyMainActivity".equals(name.getValueAsString()))) {
                    applyBrand(component, mark.getResourceId());
                }
                if (name != null && FULLSCREEN_ACTIVITY.equals(name.getValueAsString())) {
                    var configuration = component.getOrCreateAndroidAttribute("configChanges", 0x0101001f);
                    // Keep the responsive lyrics view through orientation and window size changes.
                    int flags = configuration.getData() | 0x0d80;
                    configuration.setValueType(ValueType.HEX);
                    configuration.setData(flags);
                }
            }
        }
        addSettingsActivity(application);
        addUpdates(manifest, application);
        seeSpotify(manifest);
        manifest.refreshFull();
        apk.keepManifestChanges();
        addFile(apk, ICON, Files.readAllBytes(icon));
        addFile(apk, "assets/lyssna_icon_license.txt", Files.readAllBytes(license));
        return fields.toString();
    }

    private static void addSettingsActivity(ResXmlElement application) {
        var activity = application.newElement("activity");
        activity.getOrCreateAndroidAttribute("name", 0x01010003).setValueAsString(SETTINGS_ACTIVITY);
        activity.getOrCreateAndroidAttribute("label", 0x01010001).setValueAsString("Lyssna Settings");
        activity.getOrCreateAndroidAttribute("exported", 0x01010010).setValueAsBoolean(false);
        var configuration = activity.getOrCreateAndroidAttribute("configChanges", 0x0101001f);
        configuration.setValueType(ValueType.HEX);
        configuration.setData(0x0db0);
        // The settings screen resizes for the keyboard while a preset name is typed.
        var keyboard = activity.getOrCreateAndroidAttribute("windowSoftInputMode", 0x0101022b);
        keyboard.setValueType(ValueType.HEX);
        keyboard.setData(0x10);
    }

    private static void addUpdates(com.reandroid.arsc.chunk.xml.AndroidManifestBlock manifest, ResXmlElement application) {
        manifest.addUsesPermission("android.permission.REQUEST_INSTALL_PACKAGES");
        manifest.addUsesPermission("android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION");
        var provider = application.newElement("provider");
        provider.getOrCreateAndroidAttribute("name", 0x01010003).setValueAsString(STARTUP);
        provider.getOrCreateAndroidAttribute("authorities", 0x01010018).setValueAsString(LYSSNA_PACKAGE + ".startup");
        provider.getOrCreateAndroidAttribute("exported", 0x01010010).setValueAsBoolean(false);
    }

    /** Android hides other apps unless they are named here. The login guide checks whether Spotify takes the login link. */
    private static void seeSpotify(com.reandroid.arsc.chunk.xml.AndroidManifestBlock manifest) throws IOException {
        var queries = manifest.getManifestElement().getElements("queries");
        if (!queries.hasNext()) throw new IOException("The host manifest has no queries");
        ((ResXmlElement) queries.next()).newElement("package")
            .getOrCreateAndroidAttribute("name", 0x01010003).setValueAsString(HOST_PACKAGE);
    }

    private static void replaceSplashIcon(ApkModule apk, int iconResId) throws IOException {
        var source = apk.getInputSource("res/drawable/launcher_screen.xml");
        if (source == null) return;
        var xml = new com.reandroid.arsc.chunk.xml.ResXmlDocument();
        try (var stream = source.openStream()) {
            xml.readBytes(stream);
        }
        replaceSplashBitmapSrc(xml.getDocumentElement(), iconResId);
        xml.refreshFull();
        addFile(apk, "res/drawable/launcher_screen.xml", xml.getBytes());
    }

    private static void replaceSplashBitmapSrc(ResXmlElement element, int iconResId) {
        if (element == null) return;
        if ("bitmap".equals(element.getName())) {
            var src = element.searchAttributeByResourceId(0x01010119);
            if (src != null) {
                src.setValueType(ValueType.REFERENCE);
                src.setData(iconResId);
            }
        }
        var children = element.getElements();
        while (children.hasNext()) {
            replaceSplashBitmapSrc((ResXmlElement) children.next(), iconResId);
        }
    }

    private static void renameStringResource(com.reandroid.arsc.chunk.TableBlock table, int resourceId, String value) {
        var entry = table.getResource(resourceId);
        if (entry != null) {
            for (var item : entry) {
                if (item != null && item.getResValue() != null) {
                    item.setValueAsString(value);
                }
            }
        }
    }

    private static void renamePermissionsAndAuthorities(ResXmlElement element) {
        // Rewrite package-scoped permissions and ContentProvider authorities so Lyssna can install alongside Spotify.
        var attrs = element.getAttributes();
        while (attrs.hasNext()) {
            var attr = attrs.next();
            if (attr.getValueType() != ValueType.STRING) continue;
            String value = attr.getValueAsString();
            if (value == null) continue;
            int id = attr.getNameId();
            if ((id == 0x01010003 || id == 0x01010006 || id == 0x01010018)
                && value.startsWith(HOST_PACKAGE + ".")) {
                String tag = element.getName();
                if (id == 0x01010018 || id == 0x01010006
                    || "permission".equals(tag) || "uses-permission".equals(tag)) {
                    attr.setValueAsString(LYSSNA_PACKAGE + value.substring(HOST_PACKAGE.length()));
                }
            }
        }
        var children = element.getElements();
        while (children.hasNext()) {
            renamePermissionsAndAuthorities((ResXmlElement) children.next());
        }
    }

    private static boolean isLauncher(ResXmlElement component) {
        var filters = component.getElements("intent-filter");
        while (filters.hasNext()) {
            var categories = ((ResXmlElement) filters.next()).getElements("category");
            while (categories.hasNext()) {
                var attribute = ((ResXmlElement) categories.next()).searchAttributeByResourceId(0x01010003);
                if (attribute != null && "android.intent.category.LAUNCHER".equals(attribute.getValueAsString())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void applyBrand(ResXmlElement component, int icon) {
        component.getOrCreateAndroidAttribute("label", 0x01010001).setValueAsString("Lyssna");
        var iconAttribute = component.getOrCreateAndroidAttribute("icon", 0x01010002);
        iconAttribute.setValueType(ValueType.REFERENCE);
        iconAttribute.setData(icon);

        var round = component.searchAttributeByName("roundIcon");
        if (round != null) {
            round.setValueType(ValueType.REFERENCE);
            round.setData(icon);
        }
    }

    private static void addFile(ApkModule apk, String alias, byte[] data) {
        apk.removeInputSource(alias);
        var source = new ByteInputSource(data, alias);
        source.setMethod(8);
        apk.add(source);
    }

    private static void addWebAssets(ApkModule apk, Path root) throws IOException {
        if (!Files.isRegularFile(root.resolve("index.html"))) throw new IOException("The desktop lyrics web bundle is missing");
        try (var paths = Files.walk(root)) {
            for (Path file : paths.filter(Files::isRegularFile).toList()) {
                String name = root.relativize(file).toString().replace('\\', '/');
                addFile(apk, "assets/lyssna-web/" + name, Files.readAllBytes(file));
            }
        }
    }

    /** Spotify refuses passwords typed into a renamed app, so the email screen opens Spotify's own login page. */
    private static int useWebLogin(ApkModule apk, String entry) throws IOException {
        byte[] bytes;
        try (var stream = apk.getInputSource(entry).openStream()) {
            bytes = stream.readAllBytes();
        }
        var dex = new DexBackedDexFile(null, bytes);
        String constructor = "-><init>(Ljava/lang/String;)V";
        int edits = 0;
        for (var klass : dex.getClasses()) {
            boolean features = klass.getInterfaces().contains(LOGIN_FEATURES);
            if (!features && !klass.getType().equals(EMAIL_SCREEN)) continue;
            for (var method : klass.getMethods()) {
                if (method.getImplementation() == null) continue;
                for (var instruction : method.getImplementation().getInstructions()) {
                    int offset = ((DexBackedInstruction) instruction).instructionStart;
                    if (features) {
                        if (!method.getName().equals("b") || !method.getParameters().isEmpty() || !method.getReturnType().equals("Z")) break;
                        // const/4 v0, 1; return v0
                        System.arraycopy(new byte[]{0x12, 0x10, 0x0f, 0}, 0, bytes, offset, 4);
                        edits++;
                        break;
                    }
                    if (!(instruction instanceof ReferenceInstruction ref)) continue;
                    String target = ref.getReference().toString();
                    int replacement;
                    if (instruction.getOpcode() == Opcode.NEW_INSTANCE && target.equals(NATIVE_EMAIL_LOGIN)) {
                        replacement = indexOf(dex.getTypeSection(), WEB_LOGIN);
                    } else if (target.equals(NATIVE_EMAIL_LOGIN + constructor)) {
                        replacement = indexOf(dex.getMethodSection(), WEB_LOGIN + constructor);
                    } else {
                        continue;
                    }
                    bytes[offset + 2] = (byte) replacement;
                    bytes[offset + 3] = (byte) (replacement >> 8);
                    edits++;
                }
            }
        }
        sealDex(bytes);
        addFile(apk, entry, bytes);
        return edits;
    }

    private static int indexOf(List<?> section, String name) throws IOException {
        for (int index = 0; index < Math.min(section.size(), 0x10000); index++) {
            if (section.get(index).toString().equals(name)) return index;
        }
        throw new IOException("The host has no " + name);
    }

    /** Recomputes the signature and checksum a DEX starts with. */
    private static void sealDex(byte[] bytes) {
        try {
            var signature = MessageDigest.getInstance("SHA-1");
            signature.update(bytes, 32, bytes.length - 32);
            System.arraycopy(signature.digest(), 0, bytes, 12, 20);
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
        var checksum = new Adler32();
        checksum.update(bytes, 12, bytes.length - 12);
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(8, (int) checksum.getValue());
    }

    private static int patchDex(ApkModule apk, String entry, DexPool patched) throws IOException {
        var source = apk.getInputSource(entry);
        DexBackedDexFile dex;
        try (var stream = source.openStream()) {
            dex = new DexBackedDexFile(null, stream.readAllBytes());
        }
        var pool = new DexPool(dex.getOpcodes());
        int hooks = 0;
        for (var klass : dex.getClasses()) {
            var methods = new ArrayList<Method>();
            int before = hooks;
            for (var method : klass.getMethods()) {
                var implementation = method.getImplementation();
                if (implementation == null) {
                    methods.add(method);
                    continue;
                }
                var original = implementation.getInstructions();
                MutableMethodImplementation edit = null;
                int index = 0;
                boolean readingLyricsState = false;
                boolean renderingLyrics = false;
                boolean checkingHostLyrics = false;
                boolean checkingHasLyrics = false;
                boolean npvCard = method.toString().equals(NPV_CARD);
                boolean npvCardHeader = method.toString().equals(NPV_CARD_HEADER);
                boolean fullscreenActivity = method.toString().equals(FULLSCREEN_CREATE);
                boolean npvTeaser = method.toString().equals(NPV_TEASER);
                boolean canvasBind = method.toString().equals(CANVAS_BIND);
                boolean embeddedPage = method.toString().equals(EMBEDDED_PAGE);
                boolean hasLyrics = method.toString().equals(HAS_LYRICS);
                boolean scrollCardFetch = method.toString().equals(SCROLL_CARD_FETCH);
                boolean scrollCardList = method.toString().equals(SCROLL_CARD_LIST);
                boolean artistCardBind = method.toString().equals(ARTIST_CARD_BIND);
                boolean artistCardPhoto = method.toString().equals(ARTIST_CARD_PHOTO);
                boolean artistCardModel = method.toString().equals(ARTIST_CARD_MODEL);
                boolean npvLyricsState = method.toString().equals(NPV_LYRICS_STATE);
                boolean npvCardLoader = method.toString().equals(NPV_CARD_LOADER);
                boolean afterThrowable = false;
                boolean wrappingScrollCardSingle = false;
                boolean readingScrollSections = false;
                boolean readingCardTitle = false;
                int failure = 0;
                int nopRemaining = 0;
                if (method.toString().equals(SIDE_MENU)) {
                    edit = new MutableMethodImplementation(implementation);
                    int providers = implementation.getRegisterCount() - 1;
                    edit.addInstruction(0, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE, providers, 1,
                        new ImmutableMethodReference(MENU, "withRows", List.of("Ljava/util/List;"), "Ljava/util/List;")));
                    edit.addInstruction(1, new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT, providers));
                    hooks++;
                    index = 2;
                }
                if (method.toString().equals(EMAIL_LAYOUT)) {
                    edit = new MutableMethodImplementation(implementation);
                    // The ways to log in are the fourth of twenty parameters.
                    int logins = implementation.getRegisterCount() - 17;
                    edit.addInstruction(0, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE, logins, 1,
                        new ImmutableMethodReference(LOGIN_GUIDE, "otherLogins", List.of("Ljava/lang/Object;"), "Ljava/lang/Object;")));
                    edit.addInstruction(1, new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT, logins));
                    edit.addInstruction(2, new BuilderInstruction21c(Opcode.CHECK_CAST, logins, new ImmutableTypeReference("Lp/g0a0;")));
                    hooks++;
                    index = 3;
                }
                if (LYRICS_SERVICES.contains(method.toString())) {
                    edit = new MutableMethodImplementation(implementation);
                    edit.addInstruction(0, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE,
                        implementation.getRegisterCount() - 1, 1, new ImmutableMethodReference(
                            "Lorg/lyssna/android/lyrics/HostLyrics;", "connect", List.of("Ljava/lang/Object;"), "V")));
                    hooks++;
                    index = 1;
                }
                if (method.toString().equals(FOLLOW_LINK)) {
                    edit = new MutableMethodImplementation(implementation);
                    var rest = edit.newLabelForIndex(0);
                    // The link is the second of four parameters.
                    edit.addInstruction(0, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE,
                        implementation.getRegisterCount() - 3, 1,
                        new ImmutableMethodReference(MENU, "opens", List.of("Ljava/lang/String;"), "Z")));
                    edit.addInstruction(1, new BuilderInstruction11x(Opcode.MOVE_RESULT, 0));
                    edit.addInstruction(2, new BuilderInstruction21t(Opcode.IF_EQZ, 0, rest));
                    edit.addInstruction(3, new BuilderInstruction10x(Opcode.RETURN_VOID));
                    hooks++;
                    index = 4;
                }
                for (var instruction : original) {
                    if (nopRemaining > 0) {
                        edit.replaceInstruction(index, new BuilderInstruction10x(Opcode.NOP));
                        nopRemaining--;
                        index++;
                        continue;
                    }
                    if (npvCardLoader && instruction.getOpcode() == Opcode.SGET_OBJECT
                        && ((ReferenceInstruction) instruction).getReference().toString().equals(NPV_CARD_ABSENT)) {
                        if (edit == null) edit = new MutableMethodImplementation(implementation);
                        int target = ((OneRegisterInstruction) instruction).getRegisterA();
                        var fallback = new ImmutableMethodReference(ADDON, "missingNpvCard",
                            List.of("Ljava/lang/String;", "Ljava/lang/String;"), "Ljava/lang/Object;");
                        // v11 is trackUri and v12 is playbackId in Lp/s6g0;->a.
                        edit.replaceInstruction(index, new BuilderInstruction35c(
                            Opcode.INVOKE_STATIC, 2, 11, 12, 0, 0, 0, fallback));
                        edit.addInstruction(index + 1, new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT, target));
                        hooks++;
                        index += 2;
                        continue;
                    }
                    if (npvCardLoader && instruction.getOpcode() == Opcode.CONST_STRING
                        && ((ReferenceInstruction) instruction).getReference().toString().equals(NPV_CARD_ERROR_LOG)) {
                        if (edit == null) edit = new MutableMethodImplementation(implementation);
                        int target = ((OneRegisterInstruction) instruction).getRegisterA();
                        var fallback = new ImmutableMethodReference(ADDON, "missingNpvCard",
                            List.of("Ljava/lang/String;", "Ljava/lang/String;"), "Ljava/lang/Object;");
                        // Replace Logger.e + new Lp/i6g0;(error) with a fallback Lp/l6g0; card before v11 is overwritten.
                        edit.replaceInstruction(index, new BuilderInstruction35c(
                            Opcode.INVOKE_STATIC, 2, 11, 12, 0, 0, 0, fallback));
                        edit.addInstruction(index + 1, new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT, target));
                        nopRemaining = 4;
                        hooks++;
                        index += 2;
                        continue;
                    }
                    if (npvLyricsState && afterThrowable && instruction.getOpcode() == Opcode.SGET_OBJECT
                        && ((ReferenceInstruction) instruction).getReference().toString().equals(LYRICS_ABSENT)) {
                        // Keep the NPV lyrics card mounted when the host lookup fails so Lyssna can fill it.
                        if (edit == null) edit = new MutableMethodImplementation(implementation);
                        int target = ((OneRegisterInstruction) instruction).getRegisterA();
                        // A parameterless proto breaks dexlib2's proto ordering, so pass the failure along.
                        edit.replaceInstruction(index, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE, failure, 1,
                            new ImmutableMethodReference(ADDON, "missingLyrics", List.of("Ljava/lang/Object;"), "Ljava/lang/Object;")));
                        edit.addInstruction(index + 1, new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT, target));
                        hooks++;
                        index++;
                    }
                    afterThrowable = npvLyricsState && instruction.getOpcode() == Opcode.CHECK_CAST
                        && ((ReferenceInstruction) instruction).getReference().toString().equals("Ljava/lang/Throwable;");
                    if (afterThrowable) failure = ((OneRegisterInstruction) instruction).getRegisterA();
                    if (usesMediaSessionConstructor(instruction)) {
                        if (edit == null) edit = new MutableMethodImplementation(implementation);
                        int receiver = instruction instanceof RegisterRangeInstruction range
                            ? range.getStartRegister() : ((FiveRegisterInstruction) instruction).getRegisterC();
                        edit.addInstruction(index + 1, call("registerSession", MEDIA_SESSION, receiver));
                        hooks++;
                        index++;
                    }
                    if (klass.getType().equals(LYRICS_STATE_MAPPER) && method.getName().equals("invoke")
                        && instruction instanceof ReferenceInstruction ref) {
                        if (instruction.getOpcode() == Opcode.CHECK_CAST
                            && ref.getReference().toString().equals(NOW_PLAYING_LYRICS)) {
                            readingLyricsState = true;
                        }
                        if (readingLyricsState && ref.getReference() instanceof MethodReference called
                            && called.getDefiningClass().equals(PLAYER_STATE) && called.getName().equals("track")) {
                            if (edit == null) edit = new MutableMethodImplementation(implementation);
                            int receiver = ((FiveRegisterInstruction) instruction).getRegisterC();
                            edit.addInstruction(index, call("registerPlayerState", "Ljava/lang/Object;", receiver));
                            readingLyricsState = false;
                            hooks++;
                            index++;
                        }
                    }
                    if (wrappingScrollCardSingle && instruction.getOpcode() == Opcode.MOVE_RESULT_OBJECT) {
                        if (edit == null) edit = new MutableMethodImplementation(implementation);
                        int target = ((OneRegisterInstruction) instruction).getRegisterA();
                        edit.addInstruction(index + 1, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE, target, 1,
                            new ImmutableMethodReference(ADDON, "fallbackLyricsSingle",
                                List.of("Ljava/lang/Object;"), "Ljava/lang/Object;")));
                        edit.addInstruction(index + 2, new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT, target));
                        wrappingScrollCardSingle = false;
                        hooks++;
                        index += 2;
                    }
                    if (scrollCardFetch && instruction instanceof ReferenceInstruction ref
                        && ref.getReference().toString().equals(HOST_LYRICS_FETCH)) {
                        wrappingScrollCardSingle = true;
                    }
                    if (artistCardBind && instruction instanceof ReferenceInstruction ref
                        && ref.getReference().toString().equals(ARTIST_CARD_VIEWS)
                        && instruction instanceof FiveRegisterInstruction call) {
                        if (edit == null) edit = new MutableMethodImplementation(implementation);
                        edit.addInstruction(index, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE, call.getRegisterD(), 1,
                            new ImmutableMethodReference(ARTIST_CARD, "prepare", List.of("Ljava/lang/Object;"), "V")));
                        // The card itself is p0, the parameter before the model.
                        edit.addInstruction(index + 2, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE,
                            implementation.getRegisterCount() - 2, 1,
                            new ImmutableMethodReference(ARTIST_CARD, "arrange", List.of("Ljava/lang/Object;"), "V")));
                        hooks++;
                        index += 2;
                    }
                    if (artistCardPhoto && instruction instanceof WideLiteralInstruction ratio
                        && (ratio.getWideLiteral() == ARTIST_PHOTO_WIDE || ratio.getWideLiteral() == ARTIST_PHOTO_TALL)) {
                        if (edit == null) edit = new MutableMethodImplementation(implementation);
                        edit.replaceInstruction(index, new BuilderInstruction51l(Opcode.CONST_WIDE,
                            ((OneRegisterInstruction) instruction).getRegisterA(), Double.doubleToRawLongBits(1 / 1.3)));
                        hooks++;
                    }
                    if (artistCardModel && instruction instanceof ReferenceInstruction ref
                        && ref.getReference().toString().equals(FORMAT_COUNT) && instruction instanceof FiveRegisterInstruction call) {
                        if (edit == null) edit = new MutableMethodImplementation(implementation);
                        edit.replaceInstruction(index, new BuilderInstruction35c(Opcode.INVOKE_STATIC, 3,
                            call.getRegisterC(), call.getRegisterD(), call.getRegisterE(), 0, 0,
                            new ImmutableMethodReference(ARTIST_CARD, "listeners", List.of("Ljava/lang/Object;", "J"), "Ljava/lang/String;")));
                        hooks++;
                    }
                    if (readingScrollSections && instruction.getOpcode() == Opcode.MOVE_RESULT_OBJECT) {
                        if (edit == null) edit = new MutableMethodImplementation(implementation);
                        int target = ((OneRegisterInstruction) instruction).getRegisterA();
                        // v2 is the ContextTrack the sections were fetched for.
                        edit.addInstruction(index + 1, new BuilderInstruction35c(Opcode.INVOKE_STATIC, 2, target, 2, 0, 0, 0,
                            new ImmutableMethodReference(ADDON, "arrangeSections",
                                List.of("Ljava/lang/Iterable;", "Ljava/lang/Object;"), "Ljava/lang/Iterable;")));
                        edit.addInstruction(index + 2, new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT, target));
                        readingScrollSections = false;
                        hooks++;
                        index += 2;
                    }
                    if (scrollCardList && instruction instanceof ReferenceInstruction ref
                        && ref.getReference().toString().equals(SCROLL_SECTIONS)) {
                        readingScrollSections = true;
                    }
                    if (checkingHasLyrics && instruction.getOpcode() == Opcode.MOVE_RESULT) {
                        if (edit == null) edit = new MutableMethodImplementation(implementation);
                        int register = ((OneRegisterInstruction) instruction).getRegisterA();
                        edit.replaceInstruction(index, new BuilderInstruction11n(Opcode.CONST_4, register, 1));
                        checkingHasLyrics = false;
                        hooks++;
                    }
                    if (hasLyrics && instruction instanceof ReferenceInstruction ref
                        && ref.getReference().toString().equals("Ljava/lang/Boolean;->parseBoolean(Ljava/lang/String;)Z")) {
                        checkingHasLyrics = true;
                    }
                    if (checkingHostLyrics && instruction.getOpcode() == Opcode.MOVE_RESULT) {
                        if (edit == null) edit = new MutableMethodImplementation(implementation);
                        int register = ((OneRegisterInstruction) instruction).getRegisterA();
                        edit.replaceInstruction(index, new BuilderInstruction11n(Opcode.CONST_4, register, 0));
                        checkingHostLyrics = false;
                        hooks++;
                    }
                    if (readingCardTitle && instruction.getOpcode() == Opcode.MOVE_RESULT_OBJECT) {
                        if (edit == null) edit = new MutableMethodImplementation(implementation);
                        int target = ((OneRegisterInstruction) instruction).getRegisterA();
                        edit.addInstruction(index + 1, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE, target, 1,
                            new ImmutableMethodReference(ADDON, "cardTitle", List.of("Ljava/lang/String;"), "Ljava/lang/String;")));
                        edit.addInstruction(index + 2, new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT, target));
                        readingCardTitle = false;
                        hooks++;
                        index += 2;
                    }
                    if (npvCard && instruction instanceof ReferenceInstruction ref && ref.getReference().toString().equals(READ_STRING)) {
                        readingCardTitle = true;
                    }
                    if (npvCard && instruction instanceof ReferenceInstruction ref) {
                        String target = ref.getReference().toString();
                        if (target.equals("Ljava/util/List;->isEmpty()Z") || target.equals("Ljava/util/Collection;->isEmpty()Z")) {
                            checkingHostLyrics = true;
                        }
                        if (instruction.getOpcode() == Opcode.CHECK_CAST && target.equals("Lp/yxh0;")) renderingLyrics = true;
                    }
                    if (fullscreenActivity && instruction instanceof ReferenceInstruction ref
                        && ref.getReference().toString().equals(SET_COMPOSE_CONTENT)) {
                        if (edit == null) edit = new MutableMethodImplementation(implementation);
                        int receiver = ((FiveRegisterInstruction) instruction).getRegisterC();
                        edit.replaceInstruction(index, call("mountFullscreen", "Landroid/app/Activity;", receiver));
                        hooks++;
                    }
                    if (canvasBind && instruction instanceof ReferenceInstruction ref
                        && ref.getReference().toString().equals(SET_VIDEO_SURFACE)
                        && instruction instanceof FiveRegisterInstruction call) {
                        if (edit == null) edit = new MutableMethodImplementation(implementation);
                        var methodRef = new ImmutableMethodReference("Lorg/lyssna/android/lyrics/CanvasExpansion;",
                            "bind", List.of("Landroid/view/View;", "Ljava/lang/Object;"), "V");
                        // The Canvas holder lives in v0 and owns the media URI for the bound view.
                        edit.addInstruction(index + 1, new BuilderInstruction35c(
                            Opcode.INVOKE_STATIC, 2, call.getRegisterD(), 0, 0, 0, 0, methodRef));
                        hooks++;
                        index++;
                    }
                    if (npvTeaser && instruction instanceof ReferenceInstruction ref
                        && instruction.getOpcode() == Opcode.CONST_STRING && ref.getReference().toString().equals("lyrics_line")) {
                        renderingLyrics = true;
                    }
                    if (npvCardHeader && instruction instanceof ReferenceInstruction ref
                        && (ref.getReference().toString().equals("Lp/ur70;-><init>(Lkotlin/jvm/functions/Function0;)V")
                            || ref.getReference().toString().equals("Lp/vr70;->a:Lp/vr70;"))) {
                        // Sharing and translation in the host card work on the host's lyrics.
                        renderingLyrics = true;
                    }
                    if (embeddedPage && instruction instanceof ReferenceInstruction ref
                        && instruction.getOpcode() == Opcode.CONST_CLASS && ref.getReference().toString().equals(EMBEDDED_PAGE_ROUTE)) {
                        // Large windows show the fullscreen page as a Compose route instead of the activity.
                        renderingLyrics = true;
                    }
                    if (renderingLyrics && instruction instanceof ReferenceInstruction ref
                        && ref.getReference().toString().equals(ELEMENT_RENDERER) && instruction instanceof RegisterRangeInstruction range) {
                        if (edit == null) edit = new MutableMethodImplementation(implementation);
                        if (npvCard || embeddedPage) {
                            var renderer = new ImmutableMethodReference(ADDON, npvCard ? "renderCard" : "renderFullscreen", List.of(
                                "Ljava/lang/Object;", "Ljava/lang/Object;", "Ljava/lang/Object;",
                                "Ljava/lang/Object;", "Ljava/lang/Object;", "I", "I"), "V");
                            edit.replaceInstruction(index, new BuilderInstruction3rc(
                                Opcode.INVOKE_STATIC_RANGE, range.getStartRegister(), range.getRegisterCount(), renderer));
                        } else {
                            edit.replaceInstruction(index, new BuilderInstruction10x(Opcode.NOP));
                        }
                        renderingLyrics = false;
                        hooks++;
                    }
                    index++;
                }
                methods.add(edit == null ? method : new ImmutableMethod(
                    method.getDefiningClass(), method.getName(), method.getParameters(),
                    method.getReturnType(), method.getAccessFlags(), method.getAnnotations(),
                    method.getHiddenApiRestrictions(), edit));
            }
            if (hooks == before) {
                pool.internClass(klass);
            } else {
                patched.internClass(withMethods(klass, methods));
            }
        }
        addDex(apk, entry, pool);
        return hooks;
    }

    private static void addDex(ApkModule apk, String entry, DexPool pool) throws IOException {
        var output = new MemoryDataStore();
        pool.writeTo(output);
        addFile(apk, entry, output.getData());
    }

    private static boolean usesMediaSessionConstructor(org.jf.dexlib2.iface.instruction.Instruction ins) {
        return ins instanceof ReferenceInstruction ref && ref.getReference() instanceof MethodReference method
            && method.getDefiningClass().equals(MEDIA_SESSION) && method.getName().equals("<init>")
            && (ins.getOpcode() == Opcode.INVOKE_DIRECT || ins.getOpcode() == Opcode.INVOKE_DIRECT_RANGE);
    }

    private static BuilderInstruction3rc call(String name, String parameter, int register) {
        return new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE, register, 1,
            new ImmutableMethodReference(ADDON, name, List.of(parameter), "V"));
    }

    private static ClassDef withMethods(ClassDef original, List<Method> methods) {
        return new ImmutableClassDef(original.getType(), original.getAccessFlags(), original.getSuperclass(),
            original.getInterfaces(), original.getSourceFile(), original.getAnnotations(), original.getFields(), methods);
    }
}
