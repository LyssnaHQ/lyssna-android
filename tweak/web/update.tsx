import { useEffect, useRef, useState } from "react";
import { ReleaseNotes } from "@desktop/release-notes";
import "./update.css";

export type UpdateState = {
  supported: boolean;
  version: string;
  spotify: string;
  phase: "idle" | "checking" | "current" | "available" | "downloading" | "ready" | "installing";
  percent: number;
  problem: string;
  /** The release is the one running now. */
  installed: boolean;
  release?: { version: string; spotify: string; size: number; notes: string; images: string[] };
};

/** Follows the app's updater. */
export function useUpdate() {
  const [state, setState] = useState<UpdateState>();
  useEffect(() => {
    window.lyssnaUpdate = setState;
    window.LyssnaAndroid?.update("state");
    return () => {
      delete window.lyssnaUpdate;
    };
  }, []);
  return state;
}

const megabytes = (size: number) => `${Math.round(size / 1_000_000)} MB`;

export function UpdateSheet() {
  const state = useUpdate();
  const [closing, setClosing] = useState(false);
  const panel = useRef<HTMLElement>(null);
  const close = () => setClosing(true);
  useEffect(() => {
    window.lyssnaClose = close;
    return () => {
      delete window.lyssnaClose;
    };
  }, []);
  useEffect(() => {
    if (!closing) return;
    const timer = setTimeout(() => window.LyssnaAndroid?.close(), 220);
    return () => clearTimeout(timer);
  }, [closing]);
  const release = state?.release;
  const withdrawn = state && !release;
  useEffect(() => {
    if (withdrawn) window.LyssnaAndroid?.close();
  }, [withdrawn]);
  if (!release) return null;
  const { phase, installed, problem, percent } = state;
  const act = (command: string) => window.LyssnaAndroid?.update(command);
  const later = () => {
    act("dismiss");
    close();
  };
  const facts = installed ? ["Installed"] : [`You have ${state.version}`, megabytes(release.size)];
  if (release.spotify && (installed || release.spotify !== state.spotify)) facts.push(`Spotify ${release.spotify}`);
  return (
    <div className={`update-stage ${closing ? "closing" : ""}`} onClick={(event) => {
      if (!panel.current?.contains(event.target as Node)) close();
    }}>
      <main ref={panel} className="update-sheet" role="dialog" aria-labelledby="update-title">
        <header>
          <img src="microphone.png" alt="" />
          <div>
            <h1 id="update-title">What’s new in Lyssna {release.version}</h1>
            <p>{facts.join(" · ")}</p>
          </div>
        </header>
        <div className="update-scroll">
          {release.images.length > 0 && (
            <div className="update-shots">
              {release.images.map((name) => (
                <img
                  key={name} src={`update/${name}`} alt=""
                  onError={(event) => { event.currentTarget.hidden = true; }}
                />
              ))}
            </div>
          )}
          {release.notes.trim() && <ReleaseNotes releases={[release]} />}
        </div>
        <footer>
          {problem && <p className="update-problem" role="status">{problem}</p>}
          {phase === "downloading" && (
            <div className="update-bar" role="progressbar" aria-label="Downloading" aria-valuenow={percent}>
              <span style={{ width: `${percent}%` }} />
            </div>
          )}
          {phase === "installing" && <p className="update-problem">Lyssna closes to finish. Open it again from your home screen.</p>}
          <div className="update-buttons">
            {installed ? <button type="button" className="primary" onClick={later}><span>Done</span></button> : (
              <>
                {phase === "downloading"
                  ? <button type="button" onClick={() => act("cancel")}><span>Cancel</span></button>
                  : <button type="button" disabled={phase === "installing"} onClick={later}><span>Not now</span></button>}
                {phase === "ready"
                  ? <button type="button" className="primary" onClick={() => act("install")}><span>Install</span></button>
                  : (
                    <button type="button" className="primary" disabled={phase !== "available"} onClick={() => act("download")}>
                      <span>
                        {phase === "downloading" ? `Downloading ${percent}%` : phase === "installing" ? "Installing…" : "Update"}
                      </span>
                    </button>
                  )}
              </>
            )}
          </div>
        </footer>
      </main>
    </div>
  );
}
