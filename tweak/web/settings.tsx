import { useEffect, useState, type ReactNode } from "react";
import {
  ArrowDown, ArrowLeft, ArrowLeftRight, ArrowUp, ChevronRight, Download, Layers, ListFilter, Palette, Timer, type LucideIcon,
} from "lucide-react";
import {
  ANIMATOR_PARAMETERS, ANIMATOR_PRESETS, ANIMATOR_PRESET_LABELS, animatorValues, choosePreset, deletePreset,
  loadPreset, presetOf, resetValues, savePreset, setValue, type AnimatorPreset,
} from "@desktop/animator-tuning";
import { MARKER_COLOURS } from "@desktop/highlighter";
import { Toggle } from "@desktop/setting-row";
import { WORD_FILTERS } from "@desktop/word-filter";
import {
  clean, DEFAULTS, DESKTOP_SIZE, FONTS, readTransfer, SOURCES, withDefaults, writeTransfer, type Settings,
} from "./preferences";
import { useUpdate } from "./update";
import "./settings.css";

type Saved = Partial<Settings>;
type Page = "appearance" | "animator" | "timing" | "sources" | "declutter" | "transfer" | "updates";
export type Playing = { uri: string; title: string };

const PAGES: [Page, string, LucideIcon][] = [
  ["appearance", "Appearance", Palette],
  ["timing", "Timing", Timer],
  ["sources", "Sources", Layers],
  ["declutter", "Spotify declutter", ListFilter],
  ["transfer", "Settings transfer", ArrowLeftRight],
  ["updates", "Updates", Download],
];
const TITLES = new Map<string, string>([
  ...PAGES.map(([id, title]) => [id, title] as const),
  ["animator", "Animator presets"],
]);

const percent = (value: number) => `${Math.round(value)}%`;
const seconds = (value: number) => `${value > 0 ? "+" : ""}${(value / 1000).toFixed(2)} s`;

function Section({ title, note, children }: { title?: string; note?: string; children: ReactNode }) {
  return (
    <section className="phone-section">
      {title && <h2>{title}</h2>}
      <div className="phone-card">{children}</div>
      {note && <p className="phone-note">{note}</p>}
    </section>
  );
}

function Switch({ label, help, checked, onChange }: {
  label: string; help?: string; checked: boolean; onChange: (checked: boolean) => void;
}) {
  return (
    <label className="phone-row">
      <span className="phone-label"><span>{label}</span>{help && <small>{help}</small>}</span>
      <Toggle label={label} checked={checked} onChange={onChange} />
    </label>
  );
}

function Choice<T extends string>({ label, value, options, onChange }: {
  label: string; value: T; options: readonly (readonly [T, string])[]; onChange: (value: T) => void;
}) {
  return (
    <label className="phone-row">
      <span className="phone-label"><span>{label}</span></span>
      <select className="settings-select" value={value} onChange={(event) => onChange(event.target.value as T)}>
        {options.map(([id, name]) => <option key={id} value={id}>{name}</option>)}
      </select>
    </label>
  );
}

function Range({ label, value, min, max, step, fallback, format, onChange }: {
  label: string; value: number; min: number; max: number; step: number; fallback: number;
  format: (value: number) => string; onChange: (value: number) => void;
}) {
  const fill = Math.min(100, Math.max(0, ((value - min) / (max - min)) * 100));
  return (
    <div className="phone-row phone-range">
      <span className="phone-label"><span>{label}</span></span>
      <button type="button" className="phone-reset" disabled={value === fallback} onClick={() => onChange(fallback)}>
        <span>Reset</span>
      </button>
      <output>{format(value)}</output>
      <input
        type="range" aria-label={label} aria-valuetext={format(value)} min={min} max={max} step={step} value={value}
        style={{ "--fill": `${fill}%` } as React.CSSProperties}
        onChange={(event) => onChange(Number(event.target.value))}
      />
    </div>
  );
}

function Link({ label, icon: Icon, onClick }: { label: string; icon?: LucideIcon; onClick: () => void }) {
  return (
    <button type="button" className="phone-row phone-link" onClick={onClick}>
      {Icon && <Icon size={20} aria-hidden="true" />}
      <span className="phone-label"><span>{label}</span></span>
      <ChevronRight size={18} aria-hidden="true" />
    </button>
  );
}

function Action({ label, disabled, onClick }: { label: string; disabled?: boolean; onClick: () => void }) {
  return (
    <button type="button" className="phone-row phone-action" disabled={disabled} onClick={onClick}>
      <span className="phone-label"><span>{label}</span></span>
    </button>
  );
}

type PageProps = { settings: Settings; change: (patch: Saved) => void };

function Appearance({ settings, change }: PageProps) {
  const toggle = (key: keyof typeof DEFAULTS, label: string, help?: string) => (
    <Switch label={label} help={help} checked={!!settings[key]} onChange={(on) => change({ [key]: on })} />
  );
  const background = settings.lyrics_background ?? DEFAULTS.lyrics_background;
  return (
    <>
      <Section title="Stage">
        <Choice
          label="Background" value={background}
          options={[
            ["animated", "Animated artwork"], ["static", "Soft artwork"], ["cover", "Cover artwork"],
            ["color", "Color wash"], ["none", "Black"],
          ]}
          onChange={(lyrics_background) => change({ lyrics_background })}
        />
        {["animated", "static", "cover"].includes(background) && (
          <Range
            label="Background brightness" min={20} max={150} step={5} format={percent}
            value={settings.lyrics_background_brightness ?? 100} fallback={100}
            onChange={(lyrics_background_brightness) => change({ lyrics_background_brightness })}
          />
        )}
        {background === "cover" && (
          <Range
            label="Background blur" min={0} max={48} step={1} format={(value) => `${value} px`}
            value={settings.lyrics_background_blur ?? 0} fallback={0}
            onChange={(lyrics_background_blur) => change({ lyrics_background_blur })}
          />
        )}
        <Choice
          label="Pinned credits" value={settings.lyrics_pinned_footer ?? "no_writers"}
          options={[["off", "Off"], ["no_writers", "Without songwriters"], ["full", "Full credits"]]}
          onChange={(lyrics_pinned_footer) => change({ lyrics_pinned_footer })}
        />
        <Switch
          label="Show artwork" checked={!settings.lyrics_hide_artwork}
          onChange={(on) => change({ lyrics_hide_artwork: !on })}
        />
        {!settings.lyrics_hide_artwork && toggle("lyrics_artwork_right", "Artwork on right on wide screens")}
      </Section>
      <Section title="Type">
        <Choice
          label="Lyrics font" value={settings.lyric_font ?? ""}
          options={FONTS.map(([id, name]) => [id, name] as const)}
          onChange={(lyric_font) => change({ lyric_font })}
        />
        <Range
          label="Lyrics size" min={70} max={170} step={5} format={percent}
          value={Math.round((settings.lyric_size / DESKTOP_SIZE) * 100)} fallback={100}
          onChange={(size) => change({ lyric_size: (size * DESKTOP_SIZE) / 100 })}
        />
        <Choice
          label="Letter case" value={settings.lyrics_word_filter ?? "off"} options={WORD_FILTERS}
          onChange={(lyrics_word_filter) => change({ lyrics_word_filter })}
        />
      </Section>
      <Section title="Lyrics layout">
        {toggle("lyrics_right_align", "Align lyrics right")}
        {toggle("lyrics_flip_duet", "Flip duet sides")}
        {toggle("lyrics_wide_duet", "Wide duet lines")}
        {toggle("lyrics_section_headings", "Show lyric section headers")}
        {toggle("lyrics_simple", "Simple word animation")}
        {toggle("lyrics_minimal", "Fade completed lines")}
        {settings.lyrics_minimal && toggle("lyrics_keep_overlaps", "Keep overlapping lines")}
      </Section>
      <Section title="Effects">
        {toggle("lyrics_highlighter", "Highlighter")}
        {settings.lyrics_highlighter && (
          <Choice
            label="Highlighter color" value={settings.lyrics_highlighter_color ?? "#d4b80f"}
            options={[...MARKER_COLOURS, ["cover", "From the artwork"]]}
            onChange={(lyrics_highlighter_color) => change({ lyrics_highlighter_color })}
          />
        )}
        {toggle("space_gravity", "Space Gravity")}
        {settings.space_gravity && (
          <Range
            label="Word density" min={50} max={150} step={5} format={percent}
            value={settings.gravity_word_density ?? 100} fallback={100}
            onChange={(gravity_word_density) => change({ gravity_word_density })}
          />
        )}
        {settings.space_gravity && settings.lyrics_highlighter
          && toggle("gravity_links", "Connect sung words with ink")}
        {toggle("lyrics_visualiser", "Lyric pulse")}
        {settings.lyrics_visualiser && (
          <Range
            label="Lyric pulse opacity" min={0} max={100} step={5} format={percent}
            value={settings.lyrics_visualiser_opacity ?? 40} fallback={40}
            onChange={(lyrics_visualiser_opacity) => change({ lyrics_visualiser_opacity })}
          />
        )}
        {toggle("lyrics_translations", "Translations", "Shown when the lyrics include them.")}
        {toggle("romanized", "Romanization", "Japanese needs readings in the lyrics.")}
        {toggle("lyrics_snowfall", "Seasonal snowfall")}
        <Link label="Animator presets" onClick={() => { location.hash = "animator"; }} />
      </Section>
    </>
  );
}

function Animator({ settings, change }: PageProps) {
  const [name, setName] = useState("");
  const animator = settings.lyrics_animator ?? {};
  const preset = presetOf(animator);
  const values = animatorValues(animator);
  const update = (lyrics_animator: Settings["lyrics_animator"]) => change({ lyrics_animator });
  return (
    <>
      <Section title="Current preset">
        <Choice
          label="Animator" value={preset}
          options={ANIMATOR_PRESETS.map((id) => [id, ANIMATOR_PRESET_LABELS[id]] as const)}
          onChange={(next: AnimatorPreset) => update(choosePreset(animator, next))}
        />
      </Section>
      {preset === "Custom" && (
        <>
          <Section title="Motion and springs">
            {ANIMATOR_PARAMETERS.map((item) => (
              <Range
                key={item.id} label={item.label} min={item.min} max={item.max} step={item.step}
                value={values[item.id]} fallback={item.defaultValue}
                format={(value) => `${Number(value.toFixed(3))}${item.unit ? ` ${item.unit.trim()}` : ""}`}
                onChange={(value) => update(setValue(animator, item.id, value))}
              />
            ))}
            <Action label="Reset custom motion" onClick={() => update(resetValues(animator))} />
          </Section>
          <Section title="Save as preset">
            <div className="phone-row">
              <input
                className="phone-field" aria-label="Preset name" placeholder="Preset name" maxLength={60}
                value={name} onChange={(event) => setName(event.target.value)}
              />
              <button
                type="button" className="phone-pill" disabled={!name.trim()}
                onClick={() => { update(savePreset(animator, name.trim())); setName(""); }}
              >
                <span>Save</span>
              </button>
            </div>
          </Section>
        </>
      )}
      {!!animator.saved?.length && (
        <Section title="Saved presets">
          {animator.saved.map((item) => (
            <div className="phone-row" key={item.id}>
              <span className="phone-label"><span>{item.name}</span></span>
              <button type="button" className="phone-pill" onClick={() => update(loadPreset(animator, item.id))}>
                <span>Use</span>
              </button>
              <button type="button" className="phone-pill" onClick={() => update(deletePreset(animator, item.id))}>
                <span>Delete</span>
              </button>
            </div>
          ))}
        </Section>
      )}
    </>
  );
}

function Timing({ settings, change, playing }: PageProps & { playing?: Playing }) {
  const own = playing ? settings.lyric_song_offsets?.[playing.uri] ?? 0 : 0;
  const setOwn = (delay: number) => {
    const offsets = { ...settings.lyric_song_offsets };
    if (delay) offsets[playing!.uri] = -delay;
    else delete offsets[playing!.uri];
    change({ lyric_song_offsets: offsets });
  };
  const lead = settings.lyrics_early_scroll ? settings.lyrics_early_scroll_ms ?? 200 : 0;
  // Saved offsets move the lyric clock forward, so a delay is the opposite.
  const delay = -(settings.lyric_offset_ms ?? 0) || 0;
  return (
    <Section title="Sync" note="A positive delay shows lyrics later. A song's own delay adds to the one for all songs.">
      <Switch
        label="Spring scrolling" checked={!!settings.lyrics_smooth_scroll}
        onChange={(lyrics_smooth_scroll) => change({ lyrics_smooth_scroll })}
      />
      <Switch
        label="Return to current line button" checked={!!settings.lyrics_follow_button}
        onChange={(lyrics_follow_button) => change({ lyrics_follow_button })}
      />
      <Range
        label="Scroll lead" min={0} max={1000} step={50} value={lead} fallback={200} format={(value) => `${value} ms`}
        onChange={(value) => change({ lyrics_early_scroll: value > 0, lyrics_early_scroll_ms: value })}
      />
      <Switch
        label="Estimate missing word timing" checked={!!settings.experimental_word_sync}
        onChange={(experimental_word_sync) => change({ experimental_word_sync })}
      />
      {settings.experimental_word_sync && (
        <Switch
          label="Split words into syllables" checked={!!settings.split_existing_words}
          onChange={(split_existing_words) => change({ split_existing_words })}
        />
      )}
      <Range
        label="Delay for all songs" min={-10_000} max={10_000} step={50} value={delay} fallback={0} format={seconds}
        onChange={(value) => change({ lyric_offset_ms: -value || 0 })}
      />
      {playing && (
        <Range
          label={`Delay for ${playing.title || "this song"}`} min={-10_000} max={10_000} step={50}
          value={-own || 0} fallback={0} format={seconds} onChange={setOwn}
        />
      )}
    </Section>
  );
}

function Sources({ settings, change }: PageProps) {
  const [cleared, setCleared] = useState(false);
  const order = settings.lyrics_source_order ?? [];
  const off = settings.lyrics_sources_disabled ?? [];
  const move = (index: number, by: number) => {
    const next = [...order];
    [next[index], next[index + by]] = [next[index + by], next[index]];
    change({ lyrics_source_order: next });
  };
  return (
    <>
      <Section note="Sources run in order. Word-synced lyrics from Apple Music beat line-synced ones, except over Lyssna Lyrics. lrc.red only fills in when the sources before it have nothing.">
        {order.map((id, index) => {
          const [, title, detail] = SOURCES.find(([source]) => source === id)!;
          return (
            <div className="phone-row" key={id}>
              <span className="phone-label"><span>{title}</span><small>{detail}</small></span>
              <button
                type="button" className="phone-icon" aria-label={`Move ${title} up`} disabled={index === 0}
                onClick={() => move(index, -1)}
              >
                <ArrowUp size={18} />
              </button>
              <button
                type="button" className="phone-icon" aria-label={`Move ${title} down`}
                disabled={index === order.length - 1} onClick={() => move(index, 1)}
              >
                <ArrowDown size={18} />
              </button>
              <Toggle
                label={title} checked={!off.includes(id)}
                onChange={(on) => change({
                  lyrics_sources_disabled: on ? off.filter((item) => item !== id) : [...off, id],
                })}
              />
            </div>
          );
        })}
      </Section>
      <Section title="Cache">
        <Action
          label={cleared ? "Lyrics cache cleared" : "Clear lyrics cache"} disabled={cleared}
          onClick={() => { window.LyssnaAndroid?.clearCache(); setCleared(true); }}
        />
      </Section>
    </>
  );
}

function Declutter({ settings, change }: PageProps) {
  return (
    <Section
      title="Now Playing"
      note="The microphone button beside the queue opens the lyrics either way."
    >
      <Switch
        label="Show the lyrics card" checked={!settings.lyrics_hide_npv}
        onChange={(shown) => change({ lyrics_hide_npv: !shown })}
      />
      <Switch
        label="Show lyrics above the song title" checked={settings.lyrics_caption !== false}
        onChange={(lyrics_caption) => change({ lyrics_caption })}
      />
      <Switch
        label="Tap a Canvas to expand it" checked={settings.canvas_expand !== false}
        onChange={(canvas_expand) => change({ canvas_expand })}
      />
    </Section>
  );
}

function Updates({ settings, change }: PageProps) {
  const update = useUpdate();
  if (!update) return null;
  const { release, phase } = update;
  const act = (command: string) => window.LyssnaAndroid?.update(command);
  const busy = phase === "checking" || phase === "downloading" || phase === "installing";
  return (
    <Section
      note={update.supported ? "Updates come from Lyssna and are checked against its signature. Nothing downloads until you press Update."
        : "This copy was built from source, so it is updated by building it again."}
    >
      <div className="phone-row">
        <span className="phone-label">
          <span>Lyssna {update.version}</span><small>Spotify {update.spotify}</small>
        </span>
      </div>
      {update.supported && (
        <>
          <Switch
            label="Check for updates automatically" checked={settings.check_updates !== false}
            onChange={(check_updates) => change({ check_updates })}
          />
          {release && (
            <Link label={update.installed ? `What’s new in Lyssna ${release.version}` : `Update to Lyssna ${release.version}`} onClick={() => act("show")} />
          )}
          <Action
            label={phase === "checking" ? "Checking…" : update.problem || (phase === "current" ? "Lyssna is up to date" : "Check now")}
            disabled={busy} onClick={() => act("check")}
          />
        </>
      )}
    </Section>
  );
}

function Transfer({ saved, replace }: { saved: Saved; replace: (saved: Saved) => void }) {
  const [notice, setNotice] = useState("");
  useEffect(() => {
    window.lyssnaImport = (text, error) => {
      if (error) return setNotice(error);
      try {
        replace({ ...saved, ...readTransfer(text) });
        setNotice("Settings imported.");
      } catch {
        setNotice("This is not a Lyssna settings file.");
      }
    };
    window.lyssnaExported = setNotice;
    return () => {
      delete window.lyssnaImport;
      delete window.lyssnaExported;
    };
  }, [saved, replace]);
  return (
    <>
      <Section note="Moves matching settings and timing offsets between Lyssna for Android and desktop. Saved lyrics in a desktop file are skipped.">
        <Action label="Import settings" onClick={() => window.LyssnaAndroid?.importSettings()} />
        <Action label="Export settings" onClick={() => window.LyssnaAndroid?.exportSettings(writeTransfer(saved))} />
        <Action
          label="Reset all settings" disabled={!Object.keys(saved).length}
          onClick={() => { replace({}); setNotice("Settings reset."); }}
        />
      </Section>
      <p className="phone-note" role="status">{notice}</p>
    </>
  );
}

const currentPage = () => location.hash.slice(1);

export function SettingsScreen({ saved, onSave, playing }: {
  saved: Saved; onSave: (saved: Saved) => void; playing?: Playing;
}) {
  const [page, setPage] = useState(currentPage);
  useEffect(() => {
    const update = () => {
      setPage(currentPage());
      scrollTo(0, 0);
    };
    addEventListener("hashchange", update);
    return () => removeEventListener("hashchange", update);
  }, []);
  const settings = withDefaults(saved);
  const change = (patch: Saved) => onSave(clean({ ...saved, ...patch }));
  const back = () => (TITLES.has(page) ? history.back() : window.LyssnaAndroid?.close());
  const props = { settings, change };
  return (
    <main className="phone-settings">
      <header>
        <button type="button" className="phone-icon" aria-label="Back" onClick={back}><ArrowLeft size={22} /></button>
        <h1>{TITLES.get(page) ?? "Lyssna settings"}</h1>
      </header>
      {page === "appearance" ? <Appearance {...props} />
        : page === "animator" ? <Animator {...props} />
        : page === "timing" ? <Timing {...props} playing={playing} />
        : page === "sources" ? <Sources {...props} />
        : page === "declutter" ? <Declutter {...props} />
        : page === "updates" ? <Updates {...props} />
        : page === "transfer" ? <Transfer saved={saved} replace={onSave} />
        : (
          <Section>
            {PAGES.map(([id, title, icon]) => (
              <Link key={id} label={title} icon={icon} onClick={() => { location.hash = id; }} />
            ))}
          </Section>
        )}
    </main>
  );
}
