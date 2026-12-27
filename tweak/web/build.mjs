import { existsSync, readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { dirname, resolve } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const root = dirname(fileURLToPath(import.meta.url));
const desktop = resolve(process.argv[2] ?? resolve(root, "../../../Lyssna"));
const parser = resolve(process.argv[3] ?? resolve(desktop, "../lyssna-lyrics"));
const output = resolve(process.argv[4] ?? resolve(root, "../../build/tweak/web"));
if (!existsSync(resolve(desktop, "node_modules/vite/package.json"))) {
  throw new Error("Install the dependencies in the Lyssna desktop checkout before building the APK.");
}

const requireDesktop = createRequire(resolve(desktop, "package.json"));
const { build } = await import(pathToFileURL(requireDesktop.resolve("vite")).href);
const { default: react } = await import(pathToFileURL(requireDesktop.resolve("@vitejs/plugin-react")).href);
const frontend = resolve(desktop, "frontend");
const pkg = JSON.parse(readFileSync(resolve(desktop, "package.json"), "utf8"));

/** Android's web view can be too old for text-box (133) and scrollbar-width (121), so this spells them out. */
const forOldWebViews = {
  postcssPlugin: "lyssna-old-web-views",
  OnceExit(sheet, { AtRule, Rule }) {
    const extra = [];
    const pseudo = (rule, name, styles) => {
      const added = new Rule({ selectors: rule.selectors.map((selector) => selector + name) });
      for (const [prop, value] of Object.entries(styles)) added.append({ prop, value });
      return added;
    };
    sheet.walkDecls("text-box", ({ value, parent }) => {
      if (value !== "trim-both cap alphabetic") return;
      const fallback = new AtRule({ name: "supports", params: "not (text-box: trim-both cap alphabetic)" });
      // Metropolis rises 0.795em above its baseline and falls 0.205em below; its capitals are 0.687em tall.
      fallback.append(
        pseudo(parent, "::before", { content: '""', display: "table", "margin-bottom": "calc((1em - 1lh) / 2 - 0.108em)" }),
        pseudo(parent, "::after", { content: '""', display: "table", "margin-top": "calc((1em - 1lh) / 2 - 0.205em)" }),
      );
      extra.push([parent, fallback]);
    });
    sheet.walkDecls("scrollbar-width", ({ value, parent }) => {
      if (value === "none") extra.push([parent, pseudo(parent, "::-webkit-scrollbar", { display: "none" })]);
    });
    for (const [rule, added] of extra) rule.after(added);
  },
};

/** Strips desktop-only or document-wide invalidation rules from the Android lyrics sheet. */
const forAndroidPerf = {
  postcssPlugin: "lyssna-android-perf",
  OnceExit(sheet) {
    sheet.walkRules((rule) => {
      if (rule.selector.includes(".lyric-line.active") && rule.selector.includes("~ .lyric-line.past")) {
        rule.remove();
        return;
      }
      if (rule.selector.includes(":has(:focus-visible)") && rule.selector.includes("*")) {
        let onlyCursor = true;
        rule.walkDecls((decl) => { if (decl.prop !== "cursor") onlyCursor = false; });
        if (onlyCursor) rule.remove();
      }
    });
  },
};

function patchDesktopComponents(source) {
  let out = source;
  const replaceOnce = (label, target, replacement) => {
    const idx = out.indexOf(target);
    if (idx === -1) throw new Error(`lyssna-android-host: could not find ${label} in components.tsx`);
    if (out.indexOf(target, idx + target.length) !== -1) throw new Error(`lyssna-android-host: ambiguous ${label} in components.tsx`);
    out = out.slice(0, idx) + replacement + out.slice(idx + target.length);
  };

  if (/^function TimedLyricsPreview\(/m.test(out)) {
    out += "\nexport { TimedLyricsPreview };";
  }

  // LyricAnimator, LyricCountdown and voiceFades read the clock in rAF, so React only needs line and gap boundaries unless Highlighter or minimal mode is on.
  replaceOnce(
    "lyricMoments word marks",
    `    for (const word of line.words) {\n      marks.add(word.start_ms);\n      marks.add(word.end_ms);\n    }`,
    `    if (settings.lyrics_highlighter || settings.lyrics_minimal) {\n      for (const word of line.words) {\n        marks.add(word.start_ms);\n        marks.add(word.end_ms);\n      }\n    }`,
  );
  replaceOnce(
    "lyricMoments return key",
    `    return \`\${low}:\${Math.floor(time / LYRIC_RENDER_MS)}\`;`,
    `    return \`\${low}:\${Math.floor(time / (settings.lyrics_highlighter || settings.lyrics_minimal ? LYRIC_RENDER_MS : 750))}\`;`,
  );
  replaceOnce(
    "useLyricClock moments deps",
    `      settings.lyrics_early_scroll,\n      settings.lyrics_early_scroll_ms,\n    ],\n  );\n  const { position, wait, read } = usePlaybackClock(`,
    `      settings.lyrics_early_scroll,\n      settings.lyrics_early_scroll_ms,\n      settings.lyrics_highlighter,\n      settings.lyrics_minimal,\n    ],\n  );\n  const { position, wait, read } = usePlaybackClock(`,
  );
  replaceOnce(
    "SongLyricsPage moments deps",
    `      state.settings.space_gravity,\n      state.settings.lyrics_early_scroll,\n      state.settings.lyrics_early_scroll_ms,\n    ],`,
    `      state.settings.space_gravity,\n      state.settings.lyrics_early_scroll,\n      state.settings.lyrics_early_scroll_ms,\n      state.settings.lyrics_highlighter,\n      state.settings.lyrics_minimal,\n    ],`,
  );
  // Android renders its own seek bar in player.tsx and hides .lyrics-fullscreen-controls, so skip 150 ms desktop seek re-renders.
  replaceOnce(
    "SongLyricsPage playback key",
    `    moments &&\n      ((at) =>\n        \`\${moments(at + offset)}|\${Math.floor(at / seekStepMs)}|\${durationMs - at <= UP_NEXT_LEAD_MS}\`),`,
    `    moments &&\n      ((at) =>\n        __APP_PLATFORM__ === "android"\n          ? moments(at + offset)\n          : \`\${moments(at + offset)}|\${Math.floor(at / seekStepMs)}|\${durationMs - at <= UP_NEXT_LEAD_MS}\`),`,
  );

  // Set --lead-top on the spacer itself instead of .lyric-scroll so changing it never restyles every syllable descendant.
  replaceOnce(
    "lead-top target",
    `      container.style.setProperty(\n        "--lead-top",\n        \`\${engine.leadTop(card, compact, !!stacked, container.clientHeight, opening, focus, lines.current[0]?.offsetHeight ?? 0)}px\`,\n      );`,
    `      const leadTopPx = \`\${engine.leadTop(card, compact, !!stacked, container.clientHeight, opening, focus, lines.current[0]?.offsetHeight ?? 0)}px\`;\n      if (leadSpace.current && leadSpace.current.style.getPropertyValue("--lead-top") !== leadTopPx) leadSpace.current.style.setProperty("--lead-top", leadTopPx);`,
  );

  // Snap a preloaded fullscreen page straight to the current line on lyssnaOpen without remounting the tree or WebGL context.
  replaceOnce(
    "placed ref",
    `  const placed = useRef(false);`,
    `  const placed = useRef(false);\n  useEffect(() => {\n    const snap = () => {\n      placed.current = false;\n      backingFloor.current = undefined;\n      scroller.stopGlide();\n      animator.current?.reset();\n      setFollowing(true);\n    };\n    window.addEventListener("lyssna-snap", snap);\n    return () => window.removeEventListener("lyssna-snap", snap);\n  }, [scroller]);`,
  );

  // Keep auto-resume while browsing working without polling React 4 times a second during normal playback.
  replaceOnce(
    "resumeFollowing effect",
    `  useEffect(() => {\n    if (following || !lyrics.synced) return;\n    const container = scroll.current,\n      line = lines.current[primary];\n    if (!container || !line) return;\n    const view = container.getBoundingClientRect(),\n      box = line.getBoundingClientRect();\n    if (\n      engine.resumeFollowing(\n        performance.now(),\n        browsedAt.current,\n        box.top,\n        box.bottom,\n        view.top,\n        view.bottom,\n      )\n    )\n      setFollowing(true);\n  }, [positionMs, following, primary, lyrics.synced]);`,
    `  useEffect(() => {\n    if (following || !lyrics.synced) return;\n    const check = () => {\n      const container = scroll.current,\n        line = lines.current[primary];\n      if (!container || !line) return;\n      const view = container.getBoundingClientRect(),\n        box = line.getBoundingClientRect();\n      if (\n        engine.resumeFollowing(\n          performance.now(),\n          browsedAt.current,\n          box.top,\n          box.bottom,\n          view.top,\n          view.bottom,\n        )\n      )\n        setFollowing(true);\n    };\n    check();\n    const timer = setInterval(check, LYRIC_RENDER_MS);\n    return () => clearInterval(timer);\n  }, [positionMs, following, primary, lyrics.synced]);`,
  );

  // Skip querying end-credits on every scroll frame when credits are not being held.
  replaceOnce(
    "onScroll noteHeldRest",
    `          noteHeldRest(node, false);`,
    `          if (holdEnd.current || node.hasAttribute("data-hold-end")) noteHeldRest(node, false);`,
  );

  // Android is touch-only; skip mounting the hover-only desktop overlay scrollbar so scroll frames do not mutate range input state.
  replaceOnce(
    "OverlayScrollbar mount",
    `      {!compact && (\n        <OverlayScrollbar`,
    `      {!compact && __APP_PLATFORM__ !== "android" && (\n        <OverlayScrollbar`,
  );

  return out;
}

await build({
  configFile: false,
  root,
  base: "./",
  define: { __APP_VERSION__: JSON.stringify(pkg.version), __APP_PLATFORM__: '"android"', __LYSSNA_WEB__: "false" },
  resolve: {
    alias: [
      { find: "@desktop", replacement: frontend },
      { find: "@ttml", replacement: resolve(parser, "src/local-lyrics.ts") },
      { find: "react", replacement: resolve(desktop, "node_modules/react") },
      { find: "react-dom", replacement: resolve(desktop, "node_modules/react-dom") },
      { find: "lucide-react", replacement: resolve(desktop, "node_modules/lucide-react") },
      { find: "@fontsource-variable/inter", replacement: resolve(desktop, "node_modules/@fontsource-variable/inter") },
      { find: "@fontsource/metropolis", replacement: resolve(desktop, "node_modules/@fontsource/metropolis") },
    ],
  },
  css: { postcss: { plugins: [forOldWebViews, forAndroidPerf] } },
  plugins: [
    react({ include: /[\\/](frontend|web)[\\/].*\.[jt]sx?$/ }),
    {
      name: "lyssna-android-host",
      enforce: "pre",
      resolveId(source, importer) {
        if (source === "./bridge" && importer?.startsWith(frontend.replaceAll("\\", "/") + "/")) {
          return resolve(root, "bridge.ts");
        }
      },
      transform(source, id) {
        if (id.endsWith("/frontend/components.tsx")) {
          return patchDesktopComponents(source);
        }
      },
      generateBundle() {
        for (const [fileName, path] of [
          ["DESKTOP-LICENSE.txt", resolve(desktop, "LICENSE")],
          ["DESKTOP-THIRD-PARTY-NOTICES.txt", resolve(desktop, "THIRD_PARTY_NOTICES.md")],
          ["INTER-LICENSE.txt", resolve(desktop, "node_modules/@fontsource-variable/inter/LICENSE")],
          ["NOTO-SANS-CJK-LICENSE.txt", resolve(root, "node_modules/@fontsource-variable/noto-sans-jp/LICENSE")],
          ["TTML-PARSER-LICENSE.txt", resolve(parser, "LICENSE")],
        ]) {
          this.emitFile({ type: "asset", fileName, source: readFileSync(path, "utf8") });
        }
      },
    },
  ],
  build: { outDir: output, emptyOutDir: true, target: "chrome110", reportCompressedSize: false },
});
