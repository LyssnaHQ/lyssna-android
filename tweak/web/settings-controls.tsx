import { useId, type CSSProperties, type ReactNode } from "react";
import { ChevronRight, Minus, Plus, RotateCcw, type LucideIcon } from "lucide-react";
import { Toggle } from "@desktop/setting-row";

export function Section({ title, note, children }: { title?: string; note?: string; children: ReactNode }) {
  return (
    <section className="phone-section">
      {title && <h2>{title}</h2>}
      <div className="phone-card">{children}</div>
      {note && <p className="phone-note">{note}</p>}
    </section>
  );
}

export function RowIcon({ icon: Icon, on = false }: { icon: LucideIcon; on?: boolean }) {
  return <span className={`row-icon ${on ? "on" : ""}`} aria-hidden="true"><Icon size={19} strokeWidth={2} /></span>;
}

export function RowText({ label, help }: { label: string; help?: string }) {
  return <span className="phone-label"><span>{label}</span>{help && <small>{help}</small>}</span>;
}

export function Switch({ icon, label, help, checked, onChange }: {
  icon: LucideIcon; label: string; help?: string; checked: boolean; onChange: (checked: boolean) => void;
}) {
  return (
    <label className="phone-row">
      <RowIcon icon={icon} on={checked} />
      <RowText label={label} help={help} />
      <Toggle label={label} checked={checked} onChange={onChange} />
    </label>
  );
}

/** Every option in view, one tap away. `draw` shows an option as a picture over its name. */
export function Choice<T extends string>({ icon, label, value, options, draw, onChange }: {
  icon: LucideIcon; label: string; value: T; options: readonly (readonly [T, string])[];
  draw?: (value: T) => ReactNode; onChange: (value: T) => void;
}) {
  const name = useId();
  const title = useId();
  return (
    <div className="phone-row phone-stack" role="radiogroup" aria-labelledby={title}>
      <RowIcon icon={icon} />
      <span className="phone-label" id={title}><span>{label}</span></span>
      <div className={draw ? "phone-tiles" : "phone-chips"}>
        {options.map(([id, text]) => (
          <label key={id}>
            <input type="radio" name={name} checked={value === id} onChange={() => onChange(id)} />
            {draw?.(id)}
            <span>{text}</span>
          </label>
        ))}
      </div>
    </div>
  );
}

export function Range({ icon, label, help, value, min, max, step, fallback, format, fine = false, onChange }: {
  icon: LucideIcon; label: string; help?: string; value: number; min: number; max: number; step: number; fallback: number;
  format: (value: number) => string;
  /** Adds buttons that move one step, for long ranges. */
  fine?: boolean;
  onChange: (value: number) => void;
}) {
  const place = (at: number) => Math.min(100, Math.max(0, ((at - min) / (max - min)) * 100));
  const from = min < 0 ? place(0) : 0;
  const to = place(value);
  const nudge = (by: number) => onChange(Math.min(max, Math.max(min, value + by)));
  return (
    <div className="phone-row phone-stack">
      <RowIcon icon={icon} on={value !== fallback} />
      <RowText label={label} help={help} />
      <button
        type="button" className="phone-reset" aria-label={`Reset ${label}`} disabled={value === fallback}
        onClick={() => onChange(fallback)}
      >
        <RotateCcw size={16} />
      </button>
      <output>{format(value)}</output>
      <div className="phone-slider">
        {fine && (
          <button type="button" className="phone-icon" aria-label={`Lower ${label}`} disabled={value <= min} onClick={() => nudge(-step)}>
            <Minus size={18} />
          </button>
        )}
        <input
          type="range" aria-label={label} aria-valuetext={format(value)} min={min} max={max} step={step} value={value}
          style={{ "--from": `${Math.min(from, to)}%`, "--to": `${Math.max(from, to)}%` } as CSSProperties}
          onChange={(event) => onChange(Number(event.target.value))}
        />
        {fine && (
          <button type="button" className="phone-icon" aria-label={`Raise ${label}`} disabled={value >= max} onClick={() => nudge(step)}>
            <Plus size={18} />
          </button>
        )}
      </div>
    </div>
  );
}

export function Link({ icon, label, help, badge, onClick }: {
  icon: LucideIcon; label: string; help?: string; badge?: string; onClick: () => void;
}) {
  return (
    <button type="button" className="phone-row phone-press" onClick={onClick}>
      <RowIcon icon={icon} />
      <RowText label={label} help={help} />
      {badge && <span className="phone-badge"><span>{badge}</span></span>}
      <ChevronRight className="phone-chevron" size={18} aria-hidden="true" />
    </button>
  );
}

export function Action({ icon, label, help, danger = false, disabled, onClick }: {
  icon: LucideIcon; label: string; help?: string; danger?: boolean; disabled?: boolean; onClick: () => void;
}) {
  return (
    <button type="button" className={`phone-row phone-press ${danger ? "danger" : ""}`} disabled={disabled} onClick={onClick}>
      <RowIcon icon={icon} />
      <RowText label={label} help={help} />
    </button>
  );
}
