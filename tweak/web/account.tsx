import { useEffect, useState } from "react";
import { CloudDownload, CloudUpload, LogOut, RefreshCw, UserRound, X } from "lucide-react";
import { Logo } from "@desktop/brand";
import { Action, Link, Section, Switch } from "./settings-controls";

export type AccountState = {
  supported: boolean;
  signedIn?: boolean;
  phase?: "idle" | "starting" | "waiting";
  /** Shown here and on Lyssna's website while a sign-in waits. */
  code?: string;
  problem?: string;
  /** Missing until Lyssna has said whose account it is. */
  name?: string;
  avatar?: string;
  sync?: boolean;
  busy?: boolean;
  message?: string;
  /** Both sides have settings, and the listener has to pick. */
  choose?: boolean;
};

const act = (command: string) => window.LyssnaAndroid?.account(command);

export function useAccount() {
  const [state, setState] = useState<AccountState>();
  useEffect(() => {
    window.lyssnaAccount = setState;
    act("state");
    return () => {
      delete window.lyssnaAccount;
    };
  }, []);
  return state;
}

export function AccountLink({ account, onClick }: { account?: AccountState; onClick: () => void }) {
  if (!account?.supported) return null;
  const help = !account.signedIn ? "Sign in to sync your settings"
    : account.choose ? "Choose which settings to keep"
    : account.sync ? "Settings sync is on" : "Settings sync is off";
  return (
    <Section title="Account">
      <Link icon={UserRound} label={(account.signedIn && account.name) || "Lyssna account"} help={help} onClick={onClick} />
    </Section>
  );
}

export function Account({ account }: { account?: AccountState }) {
  if (!account?.supported) return null;
  if (!account.signedIn) return <SignIn account={account} />;
  const { name, avatar, sync, busy, message, choose } = account;
  return (
    <>
      <div className="update-hero">
        {avatar?.startsWith("https://") ? <Avatar key={avatar} src={avatar} /> : <Logo size={64} />}
        <h2>{name || "Signed in"}</h2>
        <p role="status">{name ? "Signed in to Lyssna" : message || "Getting your account…"}</p>
      </div>
      <Section title="Settings" note="The delays you set for songs and your animator presets sync too.">
        <Switch
          icon={RefreshCw} label="Sync settings" checked={!!sync} onChange={(on) => act(on ? "on" : "off")}
          help={sync && (busy ? "Syncing…" : message) || "Keeps your settings the same in every Lyssna app."}
        />
        {sync && !choose && <Action icon={RefreshCw} label="Sync now" disabled={busy} onClick={() => act("sync")} />}
      </Section>
      {choose && (
        <Section title="Which settings should this device use?">
          <Action
            icon={CloudDownload} label="Use my account’s settings" help="Replaces the ones on this device."
            onClick={() => act("cloud")}
          />
          <Action
            icon={CloudUpload} label="Keep this device’s settings"
            help="Sends what you changed here to your account. The rest comes from your account." onClick={() => act("device")}
          />
          <Action icon={X} label="Don’t sync" onClick={() => act("off")} />
        </Section>
      )}
      <Section>
        <Action icon={LogOut} label="Sign out" help="Your settings stay on this device." danger onClick={() => act("signout")} />
      </Section>
    </>
  );
}

function Avatar({ src }: { src: string }) {
  const [failed, setFailed] = useState(false);
  return failed ? <Logo size={64} /> : <img className="account-avatar" src={src} alt="" onError={() => setFailed(true)} />;
}

function SignIn({ account: { phase, code, problem } }: { account: AccountState }) {
  if (phase === "waiting" && code) {
    return (
      <div className="update-hero">
        <h2>Your sign-in code</h2>
        <strong className="account-code" aria-label={[...code].join(" ")}><span>{code}</span></strong>
        <p role="status">{problem || "Lyssna’s website shows the same code. Approve the sign-in there, then come back."}</p>
        <button type="button" className="primary" onClick={() => act("browser")}><span>Continue in browser</span></button>
        <button type="button" onClick={() => act("cancel")}><span>Cancel</span></button>
      </div>
    );
  }
  return (
    <div className="update-hero">
      <Logo size={64} />
      <h2>Your settings, everywhere</h2>
      <p role="status">{problem || "Sign in to keep your lyrics settings the same on your phone and computer."}</p>
      <button type="button" className="primary" disabled={phase === "starting"} onClick={() => act("signin")}>
        <span>{phase === "starting" ? "Connecting…" : "Sign in to Lyssna"}</span>
      </button>
    </div>
  );
}
