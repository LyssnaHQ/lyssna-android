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

function makeReplacer(file, source) {
  let out = source;
  return {
    replaceOnce(label, target, replacement) {
      const idx = out.indexOf(target);
      if (idx === -1) throw new Error(`lyssna-android-host: could not find ${label} in ${file}`);
      if (out.indexOf(target, idx + target.length) !== -1) throw new Error(`lyssna-android-host: ambiguous ${label} in ${file}`);
      out = out.slice(0, idx) + replacement + out.slice(idx + target.length);
    },
    result: () => out,
  };
}

function patchKawarp(source) {
  const { replaceOnce, result } = makeReplacer("@kawarp/core", source);

  // Fuse domain warp, output saturation/vignette/dither, and optional immersive extra saturation + shade into one pass so warpFBO is never allocated or written.
  replaceOnce(
    "OUTPUT_SHADER",
    `const OUTPUT_SHADER = \`
  precision highp float;
  uniform sampler2D u_texture;
  uniform float u_saturation;
  uniform float u_dithering;
  uniform float u_time;
  uniform float u_scale;
  uniform vec2 u_resolution;
  varying vec2 v_texCoord;

  highp float hash(highp vec3 p) {
    p = fract(p * 0.1031);
    p += dot(p, p.zyx + 31.32);
    return fract((p.x + p.y) * p.z);
  }

  void main() {
    vec2 uv = (v_texCoord - 0.5) / u_scale + 0.5;
    uv = clamp(uv, 0.0, 1.0);

    vec4 color = texture2D(u_texture, uv);

    vec2 center = v_texCoord - 0.5;
    float vignette = 1.0 - dot(center, center) * 0.3;
    color.rgb *= vignette;

    float gray = dot(color.rgb, vec3(0.299, 0.587, 0.114));
    color.rgb = mix(vec3(gray), color.rgb, u_saturation);

    highp vec2 pixelPos = floor(v_texCoord * u_resolution);
    highp float noise = hash(vec3(pixelPos, floor(u_time * 60.0)));
    color.rgb += (noise - 0.5) * u_dithering;

    gl_FragColor = color;
  }
\`;`,
    `const OUTPUT_SHADER = \`
  precision highp float;
  uniform sampler2D u_texture;
  uniform float u_saturation;
  uniform float u_extraSaturation;
  uniform vec3 u_shade;
  uniform float u_dithering;
  uniform float u_time;
  uniform float u_intensity;
  uniform float u_scale;
  uniform vec2 u_resolution;
  varying vec2 v_texCoord;

  vec3 mod289(vec3 x) { return x - floor(x * (1.0 / 289.0)) * 289.0; }
  vec2 mod289(vec2 x) { return x - floor(x * (1.0 / 289.0)) * 289.0; }
  vec3 permute(vec3 x) { return mod289(((x*34.0)+1.0)*x); }

  float snoise(vec2 v) {
    const vec4 C = vec4(0.211324865405187, 0.366025403784439,
                        -0.577350269189626, 0.024390243902439);
    vec2 i  = floor(v + dot(v, C.yy));
    vec2 x0 = v - i + dot(i, C.xx);
    vec2 i1 = (x0.x > x0.y) ? vec2(1.0, 0.0) : vec2(0.0, 1.0);
    vec4 x12 = x0.xyxy + C.xxzz;
    x12.xy -= i1;
    i = mod289(i);
    vec3 p = permute(permute(i.y + vec3(0.0, i1.y, 1.0)) + i.x + vec3(0.0, i1.x, 1.0));
    vec3 m = max(0.5 - vec3(dot(x0,x0), dot(x12.xy,x12.xy), dot(x12.zw,x12.zw)), 0.0);
    m = m*m; m = m*m;
    vec3 x = 2.0 * fract(p * C.www) - 1.0;
    vec3 h = abs(x) - 0.5;
    vec3 ox = floor(x + 0.5);
    vec3 a0 = x - ox;
    m *= 1.79284291400159 - 0.85373472095314 * (a0*a0 + h*h);
    vec3 g;
    g.x = a0.x * x0.x + h.x * x0.y;
    g.yz = a0.yz * x12.xz + h.yz * x12.yw;
    return 130.0 * dot(m, g);
  }

  highp float hash(highp vec3 p) {
    p = fract(p * 0.1031);
    p += dot(p, p.zyx + 31.32);
    return fract((p.x + p.y) * p.z);
  }

  void main() {
    vec2 uv = (v_texCoord - 0.5) / u_scale + 0.5;
    uv = clamp(uv, 0.0, 1.0);

    float t = u_time * 0.05;
    vec2 warpCenter = uv - 0.5;
    float centerWeight = 1.0 - smoothstep(0.0, 0.7, length(warpCenter));
    float n1 = snoise(uv * 0.35 + vec2(t, t * 0.7));
    float n2 = snoise(uv * 0.35 + vec2(-t * 0.8, t * 0.5) + vec2(50.0, 50.0));
    float n3 = snoise(uv * 0.9 + vec2(t * 1.2, -t) + vec2(100.0, 0.0));
    float n4 = snoise(uv * 0.9 + vec2(-t, t * 1.1) + vec2(0.0, 100.0));
    vec2 warp = vec2(n1 * 0.65 + n3 * 0.35, n2 * 0.65 + n4 * 0.35) * centerWeight;
    vec2 warpedUV = clamp(uv + warp * u_intensity, 0.0, 1.0);

    vec4 color = texture2D(u_texture, warpedUV);

    vec2 center = v_texCoord - 0.5;
    float vignette = 1.0 - dot(center, center) * 0.3;
    color.rgb *= vignette;

    float gray = dot(color.rgb, vec3(0.299, 0.587, 0.114));
    color.rgb = mix(vec3(gray), color.rgb, u_saturation);

    if (u_extraSaturation != 1.0) {
      color.rgb = clamp(color.rgb, 0.0, 1.0);
      float luma709 = dot(color.rgb, vec3(0.213, 0.715, 0.072));
      color.rgb = mix(vec3(luma709), color.rgb, u_extraSaturation);
    }

    if (u_shade.x > 0.0 || u_shade.y > 0.0 || u_shade.z > 0.0) {
      color.rgb = clamp(color.rgb, 0.0, 1.0);
      float y = 1.0 - v_texCoord.y;
      float shadeAlpha = y < 0.5 ? mix(u_shade.x, u_shade.y, y * 2.0) : mix(u_shade.y, u_shade.z, (y - 0.5) * 2.0);
      color.rgb *= (1.0 - shadeAlpha);
    }

    highp vec2 pixelPos = floor(v_texCoord * u_resolution);
    highp float noise = hash(vec3(pixelPos, floor(u_time * 60.0)));
    color.rgb += (noise - 0.5) * u_dithering;

    gl_FragColor = vec4(color.rgb, 1.0);
  }
\`;`,
  );

  // Opaque WebGL backbuffer lets Viz occlusion-cull the root document layer once the canvas is visible.
  replaceOnce(
    "contextAttributes",
    `        const contextAttributes = {
            alpha: true,`,
    `        const contextAttributes = {
            alpha: false,`,
  );

  replaceOnce(
    "extra options fields",
    `    _saturation;`,
    `    _saturation;\n    _extraSaturation = 1.0;\n    _shade = [0, 0, 0];`,
  );

  replaceOnce(
    "init extra options",
    `        this._saturation = options.saturation ?? 1.5;`,
    `        this._saturation = options.saturation ?? 1.5;\n        this._extraSaturation = options.extraSaturation ?? 1.0;\n        this._shade = options.shade ?? [0, 0, 0];`,
  );

  replaceOnce(
    "create warpProgram",
    `        this.warpProgram = this.createProgram(VERTEX_SHADER, DOMAIN_WARP_SHADER);`,
    `        this.warpProgram = null;`,
  );

  replaceOnce(
    "warp and output uniforms",
    `            warp: {
                texture: gl.getUniformLocation(this.warpProgram, "u_texture"),
                time: gl.getUniformLocation(this.warpProgram, "u_time"),
                intensity: gl.getUniformLocation(this.warpProgram, "u_intensity"),
            },
            tint: {
                texture: gl.getUniformLocation(this.tintProgram, "u_texture"),
                tintColor: gl.getUniformLocation(this.tintProgram, "u_tintColor"),
                tintIntensity: gl.getUniformLocation(this.tintProgram, "u_tintIntensity"),
            },
            output: {
                texture: gl.getUniformLocation(this.outputProgram, "u_texture"),
                saturation: gl.getUniformLocation(this.outputProgram, "u_saturation"),
                dithering: gl.getUniformLocation(this.outputProgram, "u_dithering"),
                time: gl.getUniformLocation(this.outputProgram, "u_time"),
                scale: gl.getUniformLocation(this.outputProgram, "u_scale"),
                resolution: gl.getUniformLocation(this.outputProgram, "u_resolution"),
            },`,
    `            warp: null,
            tint: {
                texture: gl.getUniformLocation(this.tintProgram, "u_texture"),
                tintColor: gl.getUniformLocation(this.tintProgram, "u_tintColor"),
                tintIntensity: gl.getUniformLocation(this.tintProgram, "u_tintIntensity"),
            },
            output: {
                texture: gl.getUniformLocation(this.outputProgram, "u_texture"),
                saturation: gl.getUniformLocation(this.outputProgram, "u_saturation"),
                extraSaturation: gl.getUniformLocation(this.outputProgram, "u_extraSaturation"),
                shade: gl.getUniformLocation(this.outputProgram, "u_shade"),
                dithering: gl.getUniformLocation(this.outputProgram, "u_dithering"),
                time: gl.getUniformLocation(this.outputProgram, "u_time"),
                intensity: gl.getUniformLocation(this.outputProgram, "u_intensity"),
                scale: gl.getUniformLocation(this.outputProgram, "u_scale"),
                resolution: gl.getUniformLocation(this.outputProgram, "u_resolution"),
            },`,
  );

  replaceOnce(
    "constructor warpFBO",
    `        const initW = Math.max(1, canvas.width || 640);
        const initH = Math.max(1, canvas.height || 360);
        this.warpFBO = this.createFramebuffer(initW, initH, true);`,
    `        this.warpFBO = null;`,
  );

  replaceOnce(
    "setOptions extra",
    `        if (options.scale !== undefined)
            this.scale = options.scale;`,
    `        if (options.scale !== undefined)
            this.scale = options.scale;
        if (options.extraSaturation !== undefined)
            this._extraSaturation = options.extraSaturation;
        if (options.shade !== undefined)
            this._shade = options.shade;`,
  );

  replaceOnce(
    "resize warpFBO",
    `    resize() {
        const width = Math.max(1, this.canvas.width);
        const height = Math.max(1, this.canvas.height);
        if (this.warpFBO.width !== width || this.warpFBO.height !== height) {
            if (this.warpFBO)
                this.deleteFramebuffer(this.warpFBO);
            this.warpFBO = this.createFramebuffer(width, height, true);
        }
    }`,
    `    resize() {}`,
  );

  replaceOnce(
    "dispose warpProgram and warpFBO",
    `        gl.deleteProgram(this.warpProgram);
        gl.deleteProgram(this.outputProgram);
        gl.deleteBuffer(this.positionBuffer);
        gl.deleteBuffer(this.texCoordBuffer);
        gl.deleteTexture(this.sourceTexture);
        this.deleteFramebuffer(this.blurFBO1);
        this.deleteFramebuffer(this.blurFBO2);
        this.deleteFramebuffer(this.currentAlbumFBO);
        this.deleteFramebuffer(this.nextAlbumFBO);
        this.deleteFramebuffer(this.warpFBO);`,
    `        gl.deleteProgram(this.outputProgram);
        gl.deleteBuffer(this.positionBuffer);
        gl.deleteBuffer(this.texCoordBuffer);
        gl.deleteTexture(this.sourceTexture);
        this.deleteFramebuffer(this.blurFBO1);
        this.deleteFramebuffer(this.blurFBO2);
        this.deleteFramebuffer(this.currentAlbumFBO);
        this.deleteFramebuffer(this.nextAlbumFBO);`,
  );

  replaceOnce(
    "render single pass",
    `        const width = Math.max(1, this.canvas.width);
        const height = Math.max(1, this.canvas.height);
        if (this.warpFBO.width !== width || this.warpFBO.height !== height) {
            this.deleteFramebuffer(this.warpFBO);
            this.warpFBO = this.createFramebuffer(width, height, true);
        }`,
    `        const width = Math.max(1, this.canvas.width);
        const height = Math.max(1, this.canvas.height);`,
  );

  replaceOnce(
    "render warp+output draw",
    `        // Warp upscales the blended result to full resolution
        gl.useProgram(this.warpProgram);
        this.setupAttributes();
        gl.bindFramebuffer(gl.FRAMEBUFFER, this.warpFBO.framebuffer);
        gl.viewport(0, 0, width, height);
        gl.activeTexture(gl.TEXTURE0);
        gl.bindTexture(gl.TEXTURE_2D, currentTexture);
        gl.uniform1i(this.uniforms.warp.texture, 0);
        gl.uniform1f(this.uniforms.warp.time, time);
        gl.uniform1f(this.uniforms.warp.intensity, this._warpIntensity);
        gl.drawArrays(gl.TRIANGLES, 0, 6);
        // Output with saturation and dithering
        gl.useProgram(this.outputProgram);
        this.setupAttributes();
        gl.bindFramebuffer(gl.FRAMEBUFFER, null);
        gl.viewport(0, 0, width, height);
        gl.bindTexture(gl.TEXTURE_2D, this.warpFBO.texture);
        gl.uniform1i(this.uniforms.output.texture, 0);
        gl.uniform1f(this.uniforms.output.saturation, this._saturation);
        gl.uniform1f(this.uniforms.output.dithering, this._dithering);
        gl.uniform1f(this.uniforms.output.time, time);
        gl.uniform1f(this.uniforms.output.scale, this._scale);
        gl.uniform2f(this.uniforms.output.resolution, width, height);
        gl.drawArrays(gl.TRIANGLES, 0, 6);`,
    `        gl.useProgram(this.outputProgram);
        this.setupAttributes();
        gl.bindFramebuffer(gl.FRAMEBUFFER, null);
        gl.viewport(0, 0, width, height);
        gl.activeTexture(gl.TEXTURE0);
        gl.bindTexture(gl.TEXTURE_2D, currentTexture);
        gl.uniform1i(this.uniforms.output.texture, 0);
        gl.uniform1f(this.uniforms.output.saturation, this._saturation);
        gl.uniform1f(this.uniforms.output.extraSaturation, this._extraSaturation);
        gl.uniform3fv(this.uniforms.output.shade, this._shade);
        gl.uniform1f(this.uniforms.output.dithering, this._dithering);
        gl.uniform1f(this.uniforms.output.time, time);
        gl.uniform1f(this.uniforms.output.intensity, this._warpIntensity);
        gl.uniform1f(this.uniforms.output.scale, this._scale);
        gl.uniform2f(this.uniforms.output.resolution, width, height);
        gl.drawArrays(gl.TRIANGLES, 0, 6);`,
  );

  return result();
}

function patchAmbience(source) {
  const { replaceOnce, result } = makeReplacer("ambience.tsx", source);

  // Notify live Ambience instances when --ambience-brightness changes so in-shader shading tracks settings immediately.
  replaceOnce(
    "useBackgroundBrightness",
    `export function useBackgroundBrightness(percent = 100) {
  useEffect(() => {
    document.documentElement.style.setProperty(
      "--ambience-brightness",
      String(percent / 100),
    );
  }, [percent]);
}`,
    `let currentBrightness = 1;
const brightnessListeners = new Set<() => void>();
const immersiveShade = (b: number): [number, number, number] => [
  Math.max(0, Math.min(1, 1 - 0.74 * b)),
  Math.max(0, Math.min(1, 1 - 0.88 * b)),
  Math.max(0, Math.min(1, 1 - 0.6 * b)),
];
export function useBackgroundBrightness(percent = 100) {
  useEffect(() => {
    currentBrightness = percent / 100;
    document.documentElement.style.setProperty(
      "--ambience-brightness",
      String(currentBrightness),
    );
    brightnessListeners.forEach((fn) => fn());
  }, [percent]);
}`,
  );

  replaceOnce(
    "Kawarp init",
    `    try {
      engine = new Kawarp(canvas, {
        warpIntensity: 1,
        blurPasses: 8,
        animationSpeed: 1,
        saturation,
        dithering: 0.008,
        transitionDuration: 500,
        tintIntensity: 0,
        scale: 1,
        highPrecisionOutput: true,
      });
    } catch {`,
    `    const immersive = !!canvas.closest(".android-lyrics.immersive");
    const page = canvas.closest<HTMLElement>(".lyrics-page");
    let bakedShade = false;
    const syncGrade = () => {
      if (!immersive) return;
      (engine as unknown as { setOptions(o: Record<string, unknown>): void }).setOptions({
        extraSaturation: 1.3,
        shade: bakedShade ? immersiveShade(currentBrightness) : [0, 0, 0],
      });
    };
    const clearReady = () => {
      bakedShade = false;
      delete canvas.dataset.drawn;
      page?.removeAttribute("data-ambience-ready");
    };
    try {
      engine = new Kawarp(canvas, {
        warpIntensity: 1,
        blurPasses: 8,
        animationSpeed: 1,
        saturation,
        dithering: 0.008,
        transitionDuration: 500,
        tintIntensity: 0,
        scale: 1,
        highPrecisionOutput: true,
        ...(immersive ? { extraSaturation: 1.3, shade: [0, 0, 0] } : {}),
      } as ConstructorParameters<typeof Kawarp>[1]);
      if (immersive) canvas.dataset.shaderGrade = "1";
    } catch {
      clearReady();`,
  );

  replaceOnce(
    "webglcontextlost",
    `    const lost = (event: Event) => {
      event.preventDefault();
      setGeneration((value) => value + 1);
    };`,
    `    const lost = (event: Event) => {
      event.preventDefault();
      clearReady();
      setGeneration((value) => value + 1);
    };`,
  );

  replaceOnce(
    "brightness listener cleanup",
    `    // Background windows redraw a smaller canvas at a lower frame rate.
    const stopActivity = onWindowActivity(resize);
    reduced.addEventListener("change", restart);
    return () => {
      disposed = true;
      canvas.removeEventListener("webglcontextlost", lost);
      cancelAnimationFrame(frame);
      sizes.disconnect();
      window.removeEventListener(SLIDE_END, resize);
      observer.disconnect();
      document.removeEventListener("visibilitychange", restart);
      stopActivity();
      reduced.removeEventListener("change", restart);`,
    `    const redrawSameTime = () => {
      engine.renderFrame((engine as unknown as { accumulatedTime: number }).accumulatedTime);
    };
    const onBrightness = () => {
      syncGrade();
      if (bakedShade) redrawSameTime();
    };
    if (immersive) brightnessListeners.add(onBrightness);
    const onAnimEnd = (ev: AnimationEvent) => {
      if (!immersive || ev.animationName !== "ambience-in" || !canvas.dataset.drawn || disposed) return;
      bakedShade = true;
      syncGrade();
      redrawSameTime();
      page?.setAttribute("data-ambience-ready", "");
    };
    if (immersive) canvas.addEventListener("animationend", onAnimEnd);
    const markReady = () => {
      if (!immersive || disposed) return;
      canvas.dataset.drawn = "1";
      const hasWash = !!page?.querySelector(".player-wash img");
      // Slow artwork can arrive after the fade has already run, and its end is not announced again.
      if (!hasWash || page?.hasAttribute("data-ambience-ready") || !canvas.getAnimations().length) {
        bakedShade = true;
        syncGrade();
        redrawSameTime();
        page?.setAttribute("data-ambience-ready", "");
      }
    };
    (canvas as unknown as { __markReady?: () => void }).__markReady = markReady;
    // Background windows redraw a smaller canvas at a lower frame rate.
    const stopActivity = onWindowActivity(resize);
    reduced.addEventListener("change", restart);
    return () => {
      disposed = true;
      if (immersive) {
        brightnessListeners.delete(onBrightness);
        canvas.removeEventListener("animationend", onAnimEnd);
      }
      delete (canvas as unknown as { __markReady?: () => void }).__markReady;
      clearReady();
      canvas.removeEventListener("webglcontextlost", lost);
      cancelAnimationFrame(frame);
      sizes.disconnect();
      window.removeEventListener(SLIDE_END, resize);
      observer.disconnect();
      document.removeEventListener("visibilitychange", restart);
      stopActivity();
      reduced.removeEventListener("change", restart);`,
  );

  replaceOnce(
    "loadImage markReady",
    `  useEffect(() => {
    if (!source || following.current || motionVideo.current) return;
    let cancelled = false;
    const engine = renderer.current;
    void engine
      ?.loadImage(source)
      .then(() => {
        if (!cancelled) resume.current?.(engine.transitionDuration + 100);
      })
      .catch(() => {});
    return () => {
      cancelled = true;
    };
  }, [source, generation]);`,
    `  useEffect(() => {
    if (!source) {
      const c = surface.current;
      if (c) {
        delete c.dataset.drawn;
        c.closest<HTMLElement>(".lyrics-page")?.removeAttribute("data-ambience-ready");
      }
      return;
    }
    if (following.current || motionVideo.current) return;
    let cancelled = false;
    const engine = renderer.current;
    void engine
      ?.loadImage(source)
      .then(() => {
        if (!cancelled) {
          resume.current?.(engine.transitionDuration + 100);
          (surface.current as unknown as { __markReady?: () => void } | null)?.__markReady?.();
        }
      })
      .catch(() => {});
    return () => {
      cancelled = true;
    };
  }, [source, generation]);`,
  );

  return result();
}

function patchLyricAnimator(source) {
  const { replaceOnce, result } = makeReplacer("lyric-animator.ts", source);

  // Track non-zero glow via data-lit so 0.0% drop-shadows do not allocate Skia blur passes while keeping style.cssText identical to desktop.
  replaceOnce(
    "Piece interface",
    `interface Piece {
  element: HTMLElement;
  /** Last value written per style property, to skip redundant writes. */
  written: Map<string, string>;
}`,
    `interface Piece {
  element: HTMLElement;
  written: Map<string, string>;
  lit?: boolean;
}
function setLit(target: Piece, lit: boolean) {
  if (!!target.lit === lit) return;
  target.lit = lit;
  target.element.toggleAttribute("data-lit", lit);
}`,
  );

  replaceOnce(
    "clear data-lit",
    `function clear(target: Piece, keepGlow = false) {
  for (const property of MOTION_STYLES)
    target.element.style.removeProperty(property);
  if (!keepGlow) target.element.style.removeProperty("--glow");
  target.written.clear();
}`,
    `function clear(target: Piece, keepGlow = false) {
  for (const property of MOTION_STYLES)
    target.element.style.removeProperty(property);
  if (!keepGlow) target.element.style.removeProperty("--glow");
  if (!keepGlow) setLit(target, false);
  target.written.clear();
}`,
  );

  replaceOnce(
    "show data-lit",
    `  if (!Number.isNaN(radius))
    write(
      target,
      "--glow",
      \`0 0 \${Math.max(4, radius).toFixed(2)}px rgb(var(--voice-rgb, var(--lyric-glow-rgb, 255 255 255)) / \${opacity.toFixed(1)}%)\`,
    );`,
    `  if (!Number.isNaN(radius)) {
    setLit(target, opacity >= 0.05);
    write(
      target,
      "--glow",
      \`0 0 \${Math.max(4, radius).toFixed(2)}px rgb(var(--voice-rgb, var(--lyric-glow-rgb, 255 255 255)) / \${opacity.toFixed(1)}%)\`,
    );
  }`,
  );

  replaceOnce(
    "paintAppleHighlight data-lit",
    `  write(
    target,
    "--glow",
    \`0 0 0.14em rgb(var(--voice-rgb, var(--lyric-glow-rgb, 255 255 255)) / \${(halo * 100).toFixed(1)}%)\`,
  );`,
    `  setLit(target, halo * 100 >= 0.05);
  write(
    target,
    "--glow",
    \`0 0 0.14em rgb(var(--voice-rgb, var(--lyric-glow-rgb, 255 255 255)) / \${(halo * 100).toFixed(1)}%)\`,
  );`,
  );

  replaceOnce(
    "unlayer data-lit",
    `      .forEach((node) => node.style.removeProperty("--glow"));`,
    `      .forEach((node) => { node.style.removeProperty("--glow"); node.removeAttribute("data-lit"); });`,
  );

  return result();
}

function patchDesktopComponents(source) {
  const { replaceOnce, result } = makeReplacer("components.tsx", source);

  let suffix = "";
  if (/^function TimedLyricsPreview\(/m.test(source)) {
    suffix = "\nexport { TimedLyricsPreview };";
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
    `  const placed = useRef(false);\n  const maxScrollRef = useRef(0);\n  useEffect(() => {\n    const snap = () => {\n      placed.current = false;\n      backingFloor.current = undefined;\n      scroller.stopGlide();\n      animator.current?.reset();\n      setFollowing(true);\n    };\n    window.addEventListener("lyssna-snap", snap);\n    return () => window.removeEventListener("lyssna-snap", snap);\n  }, [scroller]);`,
  );

  replaceOnce(
    "cache maxScroll in retarget",
    `      const end = container.scrollHeight - container.clientHeight;`,
    `      const end = container.scrollHeight - container.clientHeight;\n      maxScrollRef.current = end;`,
  );

  // Keep auto-resume while browsing working without polling React 4 times a second during normal playback.
  replaceOnce(
    "resumeFollowing effect",
    `  useEffect(() => {\n    if (following || !lyrics.synced) return;\n    const container = scroll.current,\n      line = lines.current[primary];\n    if (!container || !line) return;\n    const view = container.getBoundingClientRect(),\n      box = line.getBoundingClientRect();\n    if (\n      engine.resumeFollowing(\n        performance.now(),\n        browsedAt.current,\n        box.top,\n        box.bottom,\n        view.top,\n        view.bottom,\n      )\n    )\n      setFollowing(true);\n  }, [positionMs, following, primary, lyrics.synced]);`,
    `  useEffect(() => {\n    if (following || !lyrics.synced) return;\n    const check = () => {\n      const container = scroll.current,\n        line = lines.current[primary];\n      if (!container || !line) return;\n      const view = container.getBoundingClientRect(),\n        box = line.getBoundingClientRect();\n      if (\n        engine.resumeFollowing(\n          performance.now(),\n          browsedAt.current,\n          box.top,\n          box.bottom,\n          view.top,\n          view.bottom,\n        )\n      )\n        setFollowing(true);\n    };\n    check();\n    const timer = setInterval(check, LYRIC_RENDER_MS);\n    return () => clearInterval(timer);\n  }, [positionMs, following, primary, lyrics.synced]);`,
  );

  // Mark actively fading voice-tail lines so settled ones drop their 0%-alpha drop-shadow filter and its offscreen render surface.
  replaceOnce(
    "voiceFades set data-voice-fading",
    `        main.style.setProperty(\n          "--voice-presence",\n          (1 - since / VOICE_FADE_MS).toFixed(4),\n        );`,
    `        if (!main.hasAttribute("data-voice-fading")) main.setAttribute("data-voice-fading", "");\n        main.style.setProperty(\n          "--voice-presence",\n          (1 - since / VOICE_FADE_MS).toFixed(4),\n        );`,
  );
  replaceOnce(
    "voiceFades clear data-voice-fading",
    `      for (const main of painted) {\n        if (seen.has(main)) continue;\n        main.style.removeProperty("--voice-presence");\n        painted.delete(main);\n      }`,
    `      for (const main of painted) {\n        if (seen.has(main)) continue;\n        main.style.removeProperty("--voice-presence");\n        main.removeAttribute("data-voice-fading");\n        painted.delete(main);\n      }`,
  );
  replaceOnce(
    "voiceFades cleanup data-voice-fading",
    `      for (const main of painted) main.style.removeProperty("--voice-presence");`,
    `      for (const main of painted) { main.style.removeProperty("--voice-presence"); main.removeAttribute("data-voice-fading"); }`,
  );

  // Avoid forcing synchronous style/layout on every auto-scroll frame in onScroll and presentScroll.
  replaceOnce(
    "onScroll setAtEnd",
    `          setAtEnd(\n            node.scrollTop + node.clientHeight >= node.scrollHeight - 24,\n          );\n          noteHeldRest(node, false);`,
    `          if (!following || scroller.target >= maxScrollRef.current - 48) {\n            setAtEnd(node.scrollTop + node.clientHeight >= node.scrollHeight - 24);\n          } else if (atEnd) {\n            setAtEnd(false);\n          }\n          if (holdEnd.current || node.hasAttribute("data-hold-end")) noteHeldRest(node, false);`,
  );

  replaceOnce(
    "presentScroll avoid forced layout reads",
    `function presentScroll(container: HTMLElement, position: number) {
  const zoomed = zoomedScrollScale();
  const scale = zoomed || window.devicePixelRatio || 1;
  const pixel = 1 / scale;
  let drawn: number;
  if (zoomed) {
    const snapped = Math.round(position * scale) / scale;
    container.scrollTop = snapped;
    const clamped = Math.abs(container.scrollTop - snapped) > pixel * 0.55;
    drawn = clamped
      ? container.scrollTop
      : Math.round(container.scrollTop * scale) / scale;
  } else {
    const from = container.scrollTop;
    container.scrollTop = from + Math.round((position - from) * scale) / scale;
    drawn = container.scrollTop;
  }
  const rest = drawn - position;
  const offset = Math.abs(rest) > 0.001 && Math.abs(rest) <= pixel;
  if (offset && !subpixelHolds.has(container) && container.animate)
    subpixelHolds.set(
      container,
      container.animate(
        [
          { transform: "translateY(0px)" },
          { transform: "translateY(0.001px)" },
        ],
        { duration: 1e9 },
      ),
    );
  container.style.translate = offset ? \`0 \${rest.toFixed(3)}px\` : "";
}`,
    `const lastScrollWrite = new WeakMap<HTMLElement, number>();
function presentScroll(container: HTMLElement, position: number) {
  const scale = window.devicePixelRatio || 1;
  const pixel = 1 / scale;
  const from = lastScrollWrite.get(container) ?? container.scrollTop;
  container.scrollTop = from + Math.round((position - from) * scale) / scale;
  // Read back, as phones scroll by fractions of a CSS pixel and emulated ones by whole pixels. The write has already laid the page out.
  const drawn = container.scrollTop;
  lastScrollWrite.set(container, drawn);
  const rest = drawn - position;
  const offset = Math.abs(rest) > 0.001 && Math.abs(rest) <= pixel;
  if (offset) {
    if (!subpixelHolds.has(container) && container.animate)
      subpixelHolds.set(
        container,
        container.animate(
          [{ transform: "translateY(0px)" }, { transform: "translateY(0.001px)" }],
          { duration: 1e9 },
        ),
      );
    const nextTranslate = \`0 \${rest.toFixed(3)}px\`;
    if (container.style.translate !== nextTranslate) container.style.translate = nextTranslate;
  } else if (container.style.translate) {
    container.style.translate = "";
  }
}`,
  );
  replaceOnce(
    "restScroll clear cache",
    `function restScroll(container: HTMLElement) {\n  container.style.translate = "";`,
    `function restScroll(container: HTMLElement) {\n  lastScrollWrite.delete(container);\n  container.style.translate = "";`,
  );

  // Android is touch-only; skip mounting the hover-only desktop overlay scrollbar so scroll frames do not mutate range input state.
  replaceOnce(
    "OverlayScrollbar mount",
    `      {!compact && (\n        <OverlayScrollbar`,
    `      {!compact && __APP_PLATFORM__ !== "android" && (\n        <OverlayScrollbar`,
  );

  return result() + suffix;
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
        const norm = id.replaceAll("\\", "/");
        if (norm.endsWith("/frontend/components.tsx")) return patchDesktopComponents(source);
        if (norm.endsWith("/frontend/lyric-animator.ts")) return patchLyricAnimator(source);
        if (norm.endsWith("/frontend/ambience.tsx")) return patchAmbience(source);
        if (norm.endsWith("/@kawarp/core/dist/index.js")) return patchKawarp(source);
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
