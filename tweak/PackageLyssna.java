import com.reandroid.apk.ApkModule;
import com.reandroid.archive.ByteInputSource;
import com.reandroid.arsc.chunk.xml.ResXmlElement;
import com.reandroid.arsc.value.ValueType;

import org.jf.dexlib2.Opcode;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.builder.MutableMethodImplementation;
import org.jf.dexlib2.builder.instruction.BuilderInstruction22x;
import org.jf.dexlib2.builder.instruction.BuilderInstruction3rc;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.iface.ClassDef;
import org.jf.dexlib2.iface.Method;
import org.jf.dexlib2.iface.instruction.FiveRegisterInstruction;
import org.jf.dexlib2.iface.instruction.ReferenceInstruction;
import org.jf.dexlib2.iface.instruction.RegisterRangeInstruction;
import org.jf.dexlib2.iface.reference.MethodReference;
import org.jf.dexlib2.immutable.ImmutableClassDef;
import org.jf.dexlib2.immutable.ImmutableMethod;
import org.jf.dexlib2.immutable.reference.ImmutableMethodReference;
import org.jf.dexlib2.writer.io.MemoryDataStore;
import org.jf.dexlib2.writer.pool.DexPool;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Packages Lyssna into the supported Android host build. */
final class PackageLyssna {
    private static final int HOST_VERSION_CODE = 148916405;
    private static final String MEDIA_SESSION = "Landroid/media/session/MediaSession;";
    private static final String NPV_CARD = "Lp/kdt1;->a(Lp/tkh0;Lp/j8y;Lp/j8y;Lp/j8y;Lp/j8y;Lp/j8y;Lp/tzo0;Lp/j8y;Lp/bn50;Lp/lvk;I)V";
    private static final String FULLSCREEN_LYRICS = "Lp/yph0;->invoke(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;";
    private static final String FULLSCREEN_PAGE = "Lp/pet1;->b(Lp/lrh0;Lp/bn50;Lp/tui;Lp/tzo0;Lp/pn50;Lp/bn50;Lp/lvk;I)V";
    private static final String ELEMENT_RENDERER = "Lp/ecy;->c(Lp/sra;Ljava/lang/Object;Lp/tzo0;Lp/nhf1;Lp/lvk;II)V";
    private static final String PLAYER_STATE = "Lcom/spotify/player/model/PlayerState;";
    private static final String LYRICS_STATE_MAPPER = "Lp/kq0;";
    private static final String NOW_PLAYING_LYRICS = "Lp/s6g0;";
    private static final String ADDON = "Lorg/lyssna/android/lyrics/InAppLyrics;";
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

            int instrumental = brand(apk, Path.of(args[2]), Path.of(args[3]));
            Files.writeString(Path.of(args[4]), """
                package org.lyssna.android.lyrics;

                public final class R {
                    public static final class string {
                        public static int lyssna_instrumental = 0x%08x;
                    }
                }
                """.formatted(instrumental));

            // The second pass receives the compiled lyrics module and the resource fields.
            var payload = Path.of(args[5]);
            if (!Files.isRegularFile(payload)) return;

            var patched = new DexPool(Opcodes.forApi(30));
            int playback = patchDex(apk, "classes.dex", patched) + patchDex(apk, "classes3.dex", patched);
            int mapperAndCard = patchDex(apk, "classes4.dex", patched);
            int fullscreen = patchDex(apk, "classes9.dex", patched);
            if (playback != 5 || mapperAndCard != 3 || fullscreen != 1 || apk.getInputSource("classes15.dex") != null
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

    private static int brand(ApkModule apk, Path icon, Path license) throws IOException {
        var manifest = apk.getAndroidManifest();
        var table = apk.getTableBlock();
        var appPackage = table.pickOne(0x7f);
        var mark = appPackage.getOrCreate("nodpi", "drawable", "lyssna_mark");
        mark.setValueAsString(ICON);
        var label = appPackage.getOrCreate("", "string", "lyssna_instrumental");
        label.setValueAsString("Instrumental");
        table.refreshFull();

        manifest.setMinSdkVersion(30);
        var application = manifest.getApplicationElement();
        applyBrand(application, mark.getResourceId());
        for (var elementName : List.of("activity", "activity-alias")) {
            var components = application.getElements(elementName);
            while (components.hasNext()) {
                var component = (ResXmlElement) components.next();
                if (isLauncher(component)) applyBrand(component, mark.getResourceId());
            }
        }
        manifest.refreshFull();
        apk.keepManifestChanges();
        addFile(apk, ICON, Files.readAllBytes(icon));
        addFile(apk, "assets/lyssna_icon_license.txt", Files.readAllBytes(license));
        return label.getResourceId();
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
                if (method.toString().equals(FULLSCREEN_PAGE)) {
                    edit = new MutableMethodImplementation(implementation);
                    int parameters = implementation.getRegisterCount() - 8;
                    edit.addInstruction(index++, new BuilderInstruction22x(Opcode.MOVE_OBJECT_FROM16, 0, parameters));
                    edit.addInstruction(index++, new BuilderInstruction22x(Opcode.MOVE_OBJECT_FROM16, 1, parameters + 6));
                    var observer = new ImmutableMethodReference(ADDON, "bindFullscreenPage",
                        List.of("Ljava/lang/Object;", "Ljava/lang/Object;"), "V");
                    edit.addInstruction(index++, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE, 0, 2, observer));
                    hooks++;
                }
                boolean readingLyricsState = false;
                boolean renderingLyrics = false;
                boolean npvCard = method.toString().equals(NPV_CARD);
                boolean fullscreenLyrics = method.toString().equals(FULLSCREEN_LYRICS);
                for (var instruction : original) {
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
                    if ((npvCard || fullscreenLyrics) && instruction instanceof ReferenceInstruction ref) {
                        if (npvCard && instruction.getOpcode() == Opcode.CHECK_CAST && ref.getReference().toString().equals("Lp/yxh0;")) {
                            renderingLyrics = true;
                        }
                        if (fullscreenLyrics && instruction.getOpcode() == Opcode.CONST_STRING
                            && ref.getReference().toString().equals("fullscreenLyricsTextElement")) {
                            renderingLyrics = true;
                        }
                        if (renderingLyrics && ref.getReference().toString().equals(ELEMENT_RENDERER)
                            && instruction instanceof RegisterRangeInstruction range) {
                            if (edit == null) edit = new MutableMethodImplementation(implementation);
                            var renderer = new ImmutableMethodReference(ADDON, npvCard ? "renderCard" : "renderFullscreen", List.of(
                                "Ljava/lang/Object;", "Ljava/lang/Object;", "Ljava/lang/Object;",
                                "Ljava/lang/Object;", "Ljava/lang/Object;", "I", "I"), "V");
                            edit.replaceInstruction(index, new BuilderInstruction3rc(
                                Opcode.INVOKE_STATIC_RANGE, range.getStartRegister(), range.getRegisterCount(), renderer));
                            renderingLyrics = false;
                            hooks++;
                        }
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
