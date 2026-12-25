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
  css: { postcss: { plugins: [forOldWebViews] } },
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
        if (id.endsWith("/frontend/components.tsx") && /^function TimedLyricsPreview\(/m.test(source)) {
          return source + "\nexport { TimedLyricsPreview };";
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
