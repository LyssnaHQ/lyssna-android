import { useEffect, useLayoutEffect, useRef, useState } from "react";
import {
  Activity, ALargeSmall, AlignRight, ArrowLeft, ArrowLeftRight, AudioLines, Blend, Bookmark, BookA, Captions, CaseSensitive,
  AudioWaveform, CircleCheck, Clock, Disc3, Download, Droplets, Expand, FastForward, FileDown, FlipHorizontal2, Gauge, Gift, GripVertical,
  Heading, Highlighter, History, Image, Languages, Layers, ListFilter, LocateFixed, Maximize, MicVocal, Moon, MoveHorizontal,
  MoveVertical, Music, Orbit, Palette, PanelRight, PenLine, RefreshCw, RotateCcw, Rows3, ScanText, Scissors, ScrollText,
  SlidersHorizontal, Snowflake, Sparkles, Spline, Sun, Timer, Trash2, Type, Upload, WandSparkles, Waves, Zap, type LucideIcon,
} from "lucide-react";
import {
  ANIMATOR_PARAMETERS, ANIMATOR_PRESETS, ANIMATOR_PRESET_LABELS, animatorValues, choosePreset, deletePreset,
  loadPreset, presetOf, resetValues, savePreset, setValue, type AnimatorParameterId, type AnimatorPreset,
} from "@desktop/animator-tuning";
import { Logo } from "@desktop/brand";
import { MARKER_COLOURS } from "@desktop/highlighter";
import { Toggle } from "@desktop/setting-row";
import { WORD_FILTERS, type WordFilter } from "@desktop/word-filter";
import { Account, AccountLink, useAccount, type AccountState } from "./account";
import { LyricSample, SampleSong, SAMPLE_COVER, type LiveSong } from "./lyric-sample";
import {
  clean, DEFAULTS, DESKTOP_SIZE, fontOf, FONTS, readTransfer, SOURCES, withDefaults, writeTransfer, type Settings,
} from "./preferences";
import { Action, Centred, Choice, Link, Picks, Range, RowIcon, RowText, Section, Switch } from "./settings-controls";
import { useUpdate, type UpdateState } from "./update";
import "@desktop/settings.css";
import "./settings.css";

type Saved = Partial<Settings>;
type Page = "account" | "appearance" | "animator" | "timing" | "sources" | "declutter" | "transfer" | "updates";
export type Playing = { uri: string; title?: string; artist?: string; artwork?: string };
type PageProps = { settings: Settings; change: (patch: Saved) => void };

const TITLES: Record<Page, string> = {
  account: "Lyssna account",
  appearance: "Appearance",
  animator: "Animator presets",
  timing: "Timing",
  sources: "Sources",
  declutter: "Spotify declutter",
  transfer: "Settings transfer",
  updates: "Updates",
};
const isPage = (page: string): page is Page => Object.hasOwn(TITLES, page);
const go = (page: Page) => { location.hash = page; };

const BACKGROUNDS = [
  ["animated", "Animated"], ["static", "Soft"], ["cover", "Cover"], ["color", "Color wash"], ["none", "Black"],
] as const;

const CASES: Record<WordFilter, [sample: string, name: string]> = {
  off: ["Aa", "Off"],
  sentence: ["A.", "Sentence"],
  gibberish: ["?!", "Gibberish"],
  lower: ["aa", "Lowercase"],
  upper: ["AA", "Uppercase"],
};

const percent = (value: number) => `${Math.round(value)}%`;
const seconds = (value: number) => `${value > 0 ? "+" : ""}${(value / 1000).toFixed(2)} s`;
const sizeOf = (settings: Settings) => Math.round((settings.lyric_size / DESKTOP_SIZE) * 100);
// Saved offsets move the lyric clock forward, so a delay is the opposite.
const delayOf = (settings: Settings) => -(settings.lyric_offset_ms ?? 0) || 0;

function Home({ settings, update, account }: { settings: Settings; update?: UpdateState; account?: AccountState }) {
  const background = BACKGROUNDS.find(([id]) => id === settings.lyrics_background)?.[1];
  const font = FONTS.find(([id]) => id === fontOf(settings))?.[1];
  const off = settings.lyrics_sources_disabled ?? [];
  const sources = (settings.lyrics_source_order ?? []).filter((id) => !off.includes(id))
    .map((id) => SOURCES.find(([source]) => source === id)?.[1]);
  const delay = delayOf(settings);
  const waiting = update?.release && !update.installed ? update.release.version : undefined;
  return (
    <>
      <LyricSample settings={settings} />
      <Section title="Lyrics">
        <Link
          icon={Palette} label={TITLES.appearance} help={[background, font, percent(sizeOf(settings))].filter(Boolean).join(" · ")}
          onClick={() => go("appearance")}
        />
        <Link
          icon={Timer} label={TITLES.timing} help={delay ? `All songs ${seconds(delay)}` : "No delay"}
          onClick={() => go("timing")}
        />
        <Link
          icon={Layers} label={TITLES.sources} help={sources.join(", ") || "All sources are off"}
          onClick={() => go("sources")}
        />
      </Section>
      <AccountLink account={account} onClick={() => go("account")} />
      <Section title="App">
        <Link
          icon={ListFilter} label={TITLES.declutter} help={settings.lyrics_hide_npv ? "Lyrics card hidden" : "Lyrics card shown"}
          onClick={() => go("declutter")}
        />
        <Link icon={ArrowLeftRight} label={TITLES.transfer} help="Import, export or reset" onClick={() => go("transfer")} />
        <Link
          icon={Download} label={TITLES.updates} badge={waiting && "New"}
          help={waiting ? `Lyssna ${waiting} is out` : update && `Lyssna ${update.version}`} onClick={() => go("updates")}
        />
      </Section>
    </>
  );
}

function Appearance({ settings, change }: PageProps) {
  const toggle = (icon: LucideIcon, key: keyof typeof DEFAULTS, label: string, help?: string) => (
    <Switch icon={icon} label={label} help={help} checked={!!settings[key]} onChange={(on) => change({ [key]: on })} />
  );
  const background = settings.lyrics_background ?? DEFAULTS.lyrics_background;
  return (
    <>
      <LyricSample settings={settings} />
      <Section title="Stage">
        <Choice
          icon={Image} label="Background" value={background} options={BACKGROUNDS}
          draw={(id) => <i className={`sample-art ${id}`} />}
          onChange={(lyrics_background) => change({ lyrics_background })}
        />
        {["animated", "static", "cover"].includes(background) && (
          <Range
            icon={Sun} label="Background brightness" min={20} max={150} step={5} format={percent}
            value={settings.lyrics_background_brightness ?? 100} fallback={100}
            onChange={(lyrics_background_brightness) => change({ lyrics_background_brightness })}
          />
        )}
        {background === "cover" && (
          <Range
            icon={Droplets} label="Background blur" min={0} max={48} step={1} format={(value) => `${value} px`}
            value={settings.lyrics_background_blur ?? 0} fallback={0}
            onChange={(lyrics_background_blur) => change({ lyrics_background_blur })}
          />
        )}
        <Choice
          icon={PenLine} label="Pinned credits" value={settings.lyrics_pinned_footer ?? "no_writers"}
          options={[["off", "Off"], ["no_writers", "No songwriters"], ["full", "Full"]]}
          onChange={(lyrics_pinned_footer) => change({ lyrics_pinned_footer })}
        />
        <Switch
          icon={Disc3} label="Show artwork" checked={!settings.lyrics_hide_artwork}
          onChange={(on) => change({ lyrics_hide_artwork: !on })}
        />
        {!settings.lyrics_hide_artwork
          && toggle(PanelRight, "lyrics_artwork_right", "Artwork on the right", "On wide screens.")}
      </Section>
      <Section title="Type">
        <Choice
          icon={Type} label="Lyrics font" value={fontOf(settings)}
          options={FONTS.map(([id, name]) => [id, name] as const)}
          draw={(id) => <b className="font-tile" style={{ fontFamily: FONTS.find(([font]) => font === id)![2] }}>Aa</b>}
          onChange={(lyric_font) => change({ lyric_font, lyrics_font_enabled: true })}
        />
        <Range
          icon={ALargeSmall} label="Lyrics size" min={70} max={170} step={5} format={percent}
          value={sizeOf(settings)} fallback={100}
          onChange={(size) => change({ lyric_size: (size * DESKTOP_SIZE) / 100 })}
        />
        <Choice
          icon={CaseSensitive} label="Letter case" value={settings.lyrics_word_filter ?? "off"}
          options={WORD_FILTERS.map(([id]) => [id, CASES[id][1]] as const)}
          draw={(id) => <b className="font-tile">{CASES[id][0]}</b>}
          onChange={(lyrics_word_filter) => change({ lyrics_word_filter })}
        />
      </Section>
      <Section title="Lyrics layout">
        {toggle(AlignRight, "lyrics_right_align", "Align lyrics right")}
        {toggle(FlipHorizontal2, "lyrics_flip_duet", "Flip duet sides")}
        {toggle(MoveHorizontal, "lyrics_wide_duet", "Wide duet lines")}
        <Switch
          icon={Heading} label="Show lyric section headers"
          checked={settings.lyrics_sections !== false && settings.lyrics_section_headings !== false}
          onChange={(on) => change({ lyrics_section_headings: on, ...(on && { lyrics_sections: true }) })}
        />
        {toggle(AudioLines, "lyrics_simple", "Simple word animation")}
        {toggle(Blend, "lyrics_minimal", "Fade completed lines")}
        {settings.lyrics_minimal && toggle(Rows3, "lyrics_keep_overlaps", "Keep overlapping lines")}
      </Section>
      <Section title="Effects">
        <Link
          icon={SlidersHorizontal} label={TITLES.animator} help={ANIMATOR_PRESET_LABELS[presetOf(settings.lyrics_animator)]}
          onClick={() => go("animator")}
        />
        {toggle(Highlighter, "lyrics_highlighter", "Highlighter")}
        {settings.lyrics_highlighter && (
          <Choice
            icon={Palette} label="Highlighter color" value={settings.lyrics_highlighter_color ?? "#d4b80f"}
            options={[...MARKER_COLOURS, ["cover", "Artwork"]]}
            draw={(id) => <i className={`ink ${id === "cover" ? "cover" : ""}`} style={id === "cover" ? undefined : { background: id }} />}
            onChange={(lyrics_highlighter_color) => change({ lyrics_highlighter_color })}
          />
        )}
        {toggle(Orbit, "space_gravity", "Space Gravity")}
        {settings.space_gravity && (
          <Range
            icon={Sparkles} label="Word density" min={50} max={150} step={5} format={percent}
            value={settings.gravity_word_density ?? 100} fallback={100}
            onChange={(gravity_word_density) => change({ gravity_word_density })}
          />
        )}
        {settings.space_gravity && settings.lyrics_highlighter
          && toggle(Spline, "gravity_links", "Connect sung words with ink")}
        {toggle(Activity, "lyrics_visualiser", "Lyric pulse")}
        {settings.lyrics_visualiser && (
          <Range
            icon={Sun} label="Lyric pulse opacity" min={0} max={100} step={5} format={percent}
            value={settings.lyrics_visualiser_opacity ?? 40} fallback={40}
            onChange={(lyrics_visualiser_opacity) => change({ lyrics_visualiser_opacity })}
          />
        )}
        {toggle(Snowflake, "lyrics_snowfall", "Seasonal snowfall")}
      </Section>
      <Section title="Language">
        {toggle(Languages, "lyrics_translations", "Translations", "Shown when the lyrics include them.")}
        {toggle(BookA, "romanized", "Romanization", "Japanese needs readings in the lyrics.")}
      </Section>
    </>
  );
}

const PRESETS: Record<AnimatorPreset, { icon: LucideIcon; help: string }> = {
  Lyssna: { icon: MicVocal, help: "The standard animation." },
  AppleStyle: { icon: WandSparkles, help: "A soft highlight sweeps each word. Held letters lift in turn." },
  Bouncy: { icon: AudioWaveform, help: "Words spring up as they are sung." },
  Legacy: { icon: History, help: "The earlier Lyssna animation." },
  Custom: { icon: SlidersHorizontal, help: "Your own motion, glow and blur." },
};

const MOTION_ICONS: Record<AnimatorParameterId, LucideIcon> = {
  wordPeakScale: Maximize,
  letterPeakScale: Type,
  verticalStrength: MoveVertical,
  glowStrength: Sun,
  blurStrength: Droplets,
  scaleFrequency: Gauge,
  scaleDamping: Waves,
  verticalFrequency: Gauge,
  verticalDamping: Waves,
  glowFrequency: Zap,
  glowDamping: Moon,
};

function Animator({ settings, change }: PageProps) {
  const [name, setName] = useState("");
  const animator = settings.lyrics_animator ?? {};
  const preset = presetOf(animator);
  const values = animatorValues(animator);
  const groups = [...new Set(ANIMATOR_PARAMETERS.map((item) => item.group))];
  const update = (lyrics_animator: Settings["lyrics_animator"]) => change({ lyrics_animator });
  return (
    <>
      <LyricSample settings={settings} />
      <Section>
        <Picks
          label="Animator preset" value={preset}
          options={ANIMATOR_PRESETS.map((id) => ({ id, ...PRESETS[id], name: ANIMATOR_PRESET_LABELS[id] }))}
          onChange={(next: AnimatorPreset) => update(choosePreset(animator, next))}
        />
      </Section>
      {!!animator.saved?.length && (
        <Section title="Saved presets">
          {animator.saved.map((item) => (
            <div className="phone-row" key={item.id}>
              <RowIcon icon={Bookmark} on={preset === "Custom" && animator.selected === item.id} />
              <RowText label={item.name} />
              <button type="button" className="phone-pill" onClick={() => update(loadPreset(animator, item.id))}>
                <span>Use</span>
              </button>
              <button
                type="button" className="phone-icon" aria-label={`Delete ${item.name}`}
                onClick={() => update(deletePreset(animator, item.id))}
              >
                <Centred icon={Trash2} size={18} />
              </button>
            </div>
          ))}
        </Section>
      )}
      {preset === "Custom" && (
        <>
          {groups.map((group) => (
            <Section title={group} key={group}>
              {ANIMATOR_PARAMETERS.filter((item) => item.group === group).map((item) => (
                <Range
                  key={item.id} icon={MOTION_ICONS[item.id]} label={item.label} min={item.min} max={item.max} step={item.step}
                  value={values[item.id]} fallback={item.defaultValue}
                  format={(value) => `${Number(value.toFixed(3))}${item.unit ? ` ${item.unit.trim()}` : ""}`}
                  onChange={(value) => update(setValue(animator, item.id, value))}
                />
              ))}
            </Section>
          ))}
          <Section title="Keep these values">
            <form
              className="phone-row"
              onSubmit={(event) => {
                event.preventDefault();
                if (!name.trim()) return;
                update(savePreset(animator, name.trim()));
                setName("");
              }}
            >
              <RowIcon icon={Bookmark} />
              <input
                className="phone-field" aria-label="Preset name" placeholder="Preset name" maxLength={60}
                value={name} onChange={(event) => setName(event.target.value)}
              />
              <button className="phone-pill" disabled={!name.trim()}><span>Save</span></button>
            </form>
            <Action icon={RotateCcw} label="Reset custom motion" onClick={() => update(resetValues(animator))} />
          </Section>
        </>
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
  return (
    <>
      <Section title="Delay" note="Above zero shows lyrics later. A song’s own delay adds to the one for all songs.">
        <Range
          icon={Clock} label="All songs" min={-10_000} max={10_000} step={50} value={delayOf(settings)} fallback={0}
          format={seconds} fine onChange={(value) => change({ lyric_offset_ms: -value || 0 })}
        />
        {playing && (
          <Range
            icon={Music} label={playing.title || "This song"} help="Playing now" min={-10_000} max={10_000} step={50}
            value={-own || 0} fallback={0} format={seconds} fine onChange={setOwn}
          />
        )}
      </Section>
      <Section title="Scrolling">
        <Switch
          icon={ScrollText} label="Spring scrolling" checked={!!settings.lyrics_smooth_scroll}
          onChange={(lyrics_smooth_scroll) => change({ lyrics_smooth_scroll })}
        />
        <Switch
          icon={LocateFixed} label="Return to current line button" checked={!!settings.lyrics_follow_button}
          onChange={(lyrics_follow_button) => change({ lyrics_follow_button })}
        />
        <Range
          icon={FastForward} label="Scroll lead" min={0} max={1000} step={50} value={lead} fallback={200}
          format={(value) => `${value} ms`}
          onChange={(value) => change({ lyrics_early_scroll: value > 0, lyrics_early_scroll_ms: value })}
        />
      </Section>
      <Section title="Word timing">
        <Switch
          icon={ScanText} label="Estimate missing word timing" checked={!!settings.experimental_word_sync}
          onChange={(experimental_word_sync) => change({ experimental_word_sync })}
        />
        {settings.experimental_word_sync && (
          <Switch
            icon={Scissors} label="Split words into syllables" checked={!!settings.split_existing_words}
            onChange={(split_existing_words) => change({ split_existing_words })}
          />
        )}
      </Section>
    </>
  );
}

function Sources({ settings, change }: PageProps) {
  const [cleared, setCleared] = useState(false);
  const off = settings.lyrics_sources_disabled ?? [];
  const [order, setOrder] = useState(settings.lyrics_source_order ?? []);
  const [held, setHeld] = useState<{ id: string; from: number; by: number }>();
  const swap = (index: number, by: number) => {
    const next = [...order];
    [next[index], next[index + by]] = [next[index + by], next[index]];
    setOrder(next);
    return next;
  };
  const drag = (event: React.PointerEvent, index: number) => {
    if (!held) return;
    const by = event.clientY - held.from;
    const row = event.currentTarget.closest(".phone-row")!;
    const beside = by > 0 ? row.nextElementSibling : row.previousElementSibling;
    const height = beside?.getBoundingClientRect().height ?? 0;
    if (beside && Math.abs(by) > height / 2) {
      swap(index, Math.sign(by));
      const from = held.from + Math.sign(by) * height;
      setHeld({ ...held, from, by: event.clientY - from });
    } else {
      setHeld({ ...held, by: beside ? by : 0 });
    }
  };
  const drop = () => {
    if (!held) return;
    setHeld(undefined);
    change({ lyrics_source_order: order });
  };
  return (
    <>
      <Section
        title="Order"
        note="Drag to reorder. Word-synced lyrics from Apple Music beat line-synced ones, except over Lyssna Lyrics. lrc.red and Spotify only fill in when the sources before them have nothing."
      >
        {order.map((id, index) => {
          const [, title, detail] = SOURCES.find(([source]) => source === id)!;
          const on = !off.includes(id);
          return (
            <div
              className={`phone-row phone-source ${held?.id === id ? "held" : ""} ${on ? "" : "off"}`} key={id}
              style={held?.id === id ? { translate: `0 ${held.by}px` } : undefined}
            >
              <button
                type="button" className="phone-grip" aria-label={`Move ${title}, number ${index + 1} of ${order.length}`}
                onPointerDown={(event) => {
                  event.currentTarget.setPointerCapture(event.pointerId);
                  setHeld({ id, from: event.clientY, by: 0 });
                }}
                onPointerMove={(event) => drag(event, index)} onPointerUp={drop} onPointerCancel={drop}
                onKeyDown={(event) => {
                  const by = event.key === "ArrowUp" ? -1 : event.key === "ArrowDown" ? 1 : 0;
                  if (!by) return;
                  event.preventDefault();
                  if (order[index + by]) change({ lyrics_source_order: swap(index, by) });
                }}
              >
                <Centred icon={GripVertical} size={18} />
              </button>
              <span className={`row-icon ${on ? "on" : ""}`} aria-hidden="true"><b>{index + 1}</b></span>
              <RowText label={title} help={detail} />
              <Toggle
                label={title} checked={on}
                onChange={(next) => change({
                  lyrics_sources_disabled: next ? off.filter((item) => item !== id) : [...off, id],
                })}
              />
            </div>
          );
        })}
      </Section>
      <Section title="Cache">
        <Action
          icon={cleared ? CircleCheck : Trash2} label={cleared ? "Lyrics cache cleared" : "Clear lyrics cache"}
          help="Lyrics load again the next time a song plays." disabled={cleared}
          onClick={() => { window.LyssnaAndroid?.clearCache(); setCleared(true); }}
        />
      </Section>
    </>
  );
}

function Declutter({ settings, change }: PageProps) {
  const card = !settings.lyrics_hide_npv;
  const caption = settings.lyrics_caption !== false;
  return (
    <>
      <div className="player-sketch" aria-hidden="true">
        <div>
          <i className="sample-art cover" />
          <i className={`sketch-caption ${caption ? "" : "gone"}`} />
          <i className="sketch-title" />
          <i className="sketch-seek" />
          <span><i /><i /><i /></span>
          <i className={`sketch-card ${card ? "" : "gone"}`} />
        </div>
      </div>
      <Section title="Now Playing" note="The microphone button beside the queue opens the lyrics either way.">
        <Switch
          icon={MicVocal} label="Show the lyrics card" checked={card}
          onChange={(shown) => change({ lyrics_hide_npv: !shown })}
        />
        <Switch
          icon={Captions} label="Show lyrics above the song title" checked={caption}
          onChange={(lyrics_caption) => change({ lyrics_caption })}
        />
        <Switch
          icon={Expand} label="Tap a Canvas to expand it" checked={settings.canvas_expand !== false}
          onChange={(canvas_expand) => change({ canvas_expand })}
        />
      </Section>
    </>
  );
}

function Updates({ settings, change, update }: PageProps & { update?: UpdateState }) {
  if (!update) return null;
  const { release, phase, installed } = update;
  const act = (command: string) => window.LyssnaAndroid?.update(command);
  const waiting = release && !installed;
  const status = !update.supported ? "Built from source"
    : phase === "checking" ? "Checking for updates…"
    : update.problem || (waiting ? `Lyssna ${release.version} is ready for you`
      : phase === "current" ? "Lyssna is up to date" : "Check for a newer version");
  return (
    <>
      <div className="update-hero">
        <Logo size={64} />
        <h2>Lyssna {update.version}</h2>
        <p role="status">{status}</p>
        {update.supported && (
          <button
            type="button" className={waiting ? "primary" : ""}
            disabled={phase === "checking" || (!waiting && (phase === "downloading" || phase === "installing"))}
            onClick={() => act(waiting ? "show" : "check")}
          >
            <span>{waiting ? "See what’s new" : "Check for updates"}</span>
          </button>
        )}
      </div>
      <Section
        note={update.supported ? "Updates come from Lyssna and are checked against its signature. Nothing downloads until you press Update."
          : "This copy was built from source, so it is updated by building it again."}
      >
        <div className="phone-row">
          <RowIcon icon={Music} />
          <RowText label="Spotify" />
          <output>{update.spotify}</output>
        </div>
        {update.supported && (
          <Switch
            icon={RefreshCw} label="Check automatically" checked={settings.check_updates !== false}
            onChange={(check_updates) => change({ check_updates })}
          />
        )}
        {release && installed && (
          <Link icon={Gift} label={`What’s new in Lyssna ${release.version}`} onClick={() => act("show")} />
        )}
      </Section>
    </>
  );
}

function Transfer({ saved, synced, replace, reset }: {
  saved: Saved; synced: boolean; replace: (saved: Saved) => void; reset: () => void;
}) {
  const [notice, setNotice] = useState("");
  const [asking, setAsking] = useState(false);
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
      <Section title="Settings file" note="Works between Lyssna for Android and desktop. Saved lyrics in a desktop file are skipped.">
        <Action
          icon={FileDown} label="Import settings" help="Replaces matching settings and timing offsets."
          onClick={() => window.LyssnaAndroid?.importSettings()}
        />
        <Action
          icon={Upload} label="Export settings" help="Saves a file you can keep or share."
          onClick={() => window.LyssnaAndroid?.exportSettings(writeTransfer(saved))}
        />
      </Section>
      <Section title="Start over">
        {asking ? (
          <div className="phone-row">
            <RowIcon icon={RotateCcw} />
            <RowText label="Reset everything?" />
            <button type="button" className="phone-pill" onClick={() => setAsking(false)}><span>Cancel</span></button>
            <button
              type="button" className="phone-pill danger"
              onClick={() => { reset(); setAsking(false); setNotice("Settings reset."); }}
            >
              <span>Reset</span>
            </button>
          </div>
        ) : (
          <Action
            icon={RotateCcw} label="Reset all settings" danger
            help={synced ? "Includes delays and saved animator presets. Your account keeps its copy, and syncing turns off."
              : "Includes delays and saved animator presets."}
            disabled={!Object.keys(saved).length} onClick={() => setAsking(true)}
          />
        )}
      </Section>
      <p className="phone-note" role="status">{notice}</p>
    </>
  );
}

const currentPage = () => location.hash.slice(1);

/** Shows focus rings only for people moving with keys. */
function useKeyFocus() {
  useEffect(() => {
    const root = document.documentElement;
    const key = (event: KeyboardEvent) => {
      if (event.key === "Tab" || event.key.startsWith("Arrow")) root.dataset.keys = "";
    };
    const pointer = () => { delete root.dataset.keys; };
    addEventListener("keydown", key, true);
    addEventListener("pointerdown", pointer, true);
    return () => {
      removeEventListener("keydown", key, true);
      removeEventListener("pointerdown", pointer, true);
    };
  }, []);
}

export function SettingsScreen({ saved, onSave, onReset, playing, live }: {
  saved: Saved; onSave: (saved: Saved) => void; onReset: () => void; playing?: Playing; live?: LiveSong;
}) {
  const [page, setPage] = useState(currentPage);
  const places = useRef(new Map<string, number>());
  const leaving = useRef(false);
  const update = useUpdate();
  const account = useAccount();
  useKeyFocus();
  useEffect(() => {
    let shown = currentPage();
    // The page keeps its place for when the listener comes back to it.
    const note = () => { places.current.set(shown, scrollY); };
    const turn = () => {
      const next = currentPage();
      leaving.current = next === "" || (shown === "animator" && next === "appearance");
      if (!leaving.current) places.current.delete(next);
      shown = next;
      setPage(next);
    };
    addEventListener("scroll", note, { passive: true });
    addEventListener("hashchange", turn);
    return () => {
      removeEventListener("scroll", note);
      removeEventListener("hashchange", turn);
    };
  }, []);
  useLayoutEffect(() => {
    scrollTo(0, places.current.get(page) ?? 0);
  }, [page]);
  const settings = withDefaults(saved);
  const change = (patch: Saved) => onSave(clean({ ...saved, ...patch }));
  const inside = isPage(page);
  const back = () => (inside ? history.back() : window.LyssnaAndroid?.close());
  const props = { settings, change };
  const cover = /^(https:\/\/|data:image\/)/.test(playing?.artwork ?? "") ? playing!.artwork! : SAMPLE_COVER;
  return (
    <main className="phone-settings" style={{ "--cover-art": `url("${cover}")` } as React.CSSProperties}>
      <header>
        <button type="button" className="phone-icon" aria-label="Back" onClick={back}><Centred icon={ArrowLeft} size={22} /></button>
        <h1>{inside ? TITLES[page] : "Lyssna Settings"}</h1>
      </header>
      <SampleSong value={{ title: playing?.title || "Preview", artist: playing?.artist || "Lyssna", cover, live }}>
        <div key={page} className={`phone-page ${leaving.current ? "back" : ""}`}>
          {page === "appearance" ? <Appearance {...props} />
            : page === "animator" ? <Animator {...props} />
            : page === "timing" ? <Timing {...props} playing={playing} />
            : page === "sources" ? <Sources {...props} />
            : page === "declutter" ? <Declutter {...props} />
            : page === "updates" ? <Updates {...props} update={update} />
            : page === "transfer" ? <Transfer saved={saved} synced={!!account?.sync} replace={onSave} reset={onReset} />
            : page === "account" ? <Account account={account} />
            : <Home settings={settings} update={update} account={account} />}
        </div>
      </SampleSong>
    </main>
  );
}
