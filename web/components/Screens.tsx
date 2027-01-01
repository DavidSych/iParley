"use client";
// The screens before the chat: password, profiles, and the profile's languages.
import { useEffect, useState } from "react";
import { languageFromName, suggestedLanguages, type Language } from "@/lib/languages";

export type Profile = { id: string; name: string; created: number };
export type StartedLanguage = Language & { lastPractised: number };

function Parrot({ size = 72 }: { size?: number }) {
  // eslint-disable-next-line @next/next/no-img-element
  return <img src="/icon-512.png" alt="" width={size} height={size} className="parrot" />;
}

// ---------- Password ----------

export function LoginScreen({ onLoggedIn }: { onLoggedIn: () => void }) {
  const [password, setPassword] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const submit = async () => {
    setBusy(true);
    setError(null);
    try {
      const response = await fetch("/api/login", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ password }),
      });
      if (response.ok) onLoggedIn();
      else setError((await response.json().catch(() => ({}))).error ?? "Couldn't log in");
    } catch {
      setError("Couldn't reach Parley. Check your internet connection.");
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="screen centered">
      <Parrot size={112} />
      <h1>Parley</h1>
      <p className="hint">Your language tutor. Enter the password to come in.</p>
      <form
        className="login"
        onSubmit={(e) => {
          e.preventDefault();
          submit();
        }}
      >
        <input
          className="field"
          type="password"
          autoComplete="current-password"
          placeholder="Password"
          value={password}
          onChange={(e) => setPassword(e.target.value)}
          autoFocus
        />
        <button className="btn filled" disabled={!password || busy}>
          {busy ? "…" : "Enter"}
        </button>
      </form>
      {error && <div className="error-text">{error}</div>}
    </div>
  );
}

// ---------- Profiles ----------

export function ProfilesScreen({ onSelect, onLogout }: { onSelect: (p: Profile) => void; onLogout: () => void }) {
  const [profiles, setProfiles] = useState<Profile[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [adding, setAdding] = useState(false);

  useEffect(() => {
    fetch("/api/profiles")
      .then(async (r) => {
        const data = await r.json();
        if (!r.ok) throw new Error(data.error ?? "Couldn't load the profiles");
        setProfiles(data.profiles);
      })
      .catch((e) => setError(e.message));
  }, []);

  const create = async (name: string) => {
    const response = await fetch("/api/profiles", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ name }),
    });
    const data = await response.json();
    if (!response.ok) throw new Error(data.error ?? "Couldn't create the profile");
    setAdding(false);
    onSelect(data.profile);
  };

  return (
    <div className="screen">
      <header className="top">
        <Parrot size={44} />
        <div className="grow">
          <h1>Parley</h1>
          <div className="hint">Who&apos;s learning?</div>
        </div>
        <button className="btn text" onClick={onLogout}>
          Log out
        </button>
      </header>
      {error && <div className="error-text pad">{error}</div>}
      {profiles == null && !error && <div className="hint pad">Loading…</div>}
      <div className="grid">
        {profiles?.map((p) => (
          <button key={p.id} className="card" onClick={() => onSelect(p)}>
            <div className="avatar">{p.name.charAt(0).toUpperCase()}</div>
            <div className="card-title">{p.name}</div>
          </button>
        ))}
        {profiles != null && (
          <button className="card add" onClick={() => setAdding(true)} aria-label="New profile">
            <div className="plus">+</div>
            <div className="card-title">New profile</div>
          </button>
        )}
      </div>
      {adding && <NameDialog title="New profile" placeholder="Name" onCancel={() => setAdding(false)} onSubmit={create} />}
    </div>
  );
}

function NameDialog({
  title,
  placeholder,
  onCancel,
  onSubmit,
}: {
  title: string;
  placeholder: string;
  onCancel: () => void;
  onSubmit: (name: string) => Promise<void>;
}) {
  const [name, setName] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  return (
    <div className="backdrop" onClick={onCancel}>
      <div className="dialog" onClick={(e) => e.stopPropagation()}>
        <h2>{title}</h2>
        <form
          onSubmit={async (e) => {
            e.preventDefault();
            setBusy(true);
            try {
              await onSubmit(name);
            } catch (err) {
              setError((err as Error).message);
            } finally {
              setBusy(false);
            }
          }}
        >
          <input className="field" autoFocus placeholder={placeholder} value={name} onChange={(e) => setName(e.target.value)} />
          {error && <div className="error-text">{error}</div>}
          <div className="row end">
            <button type="button" className="btn text" onClick={onCancel}>
              Cancel
            </button>
            <button className="btn filled" disabled={!name.trim() || busy}>
              Create
            </button>
          </div>
        </form>
      </div>
    </div>
  );
}

// ---------- The profile's languages ----------

function lastPractised(millis: number): string {
  const day = (m: number) => Math.floor((m - new Date(m).getTimezoneOffset() * 60000) / 86400000);
  const days = day(Date.now()) - day(millis);
  if (days <= 0) return "Today";
  if (days === 1) return "Yesterday";
  if (days < 7) return `${days} days ago`;
  if (days < 14) return "1 week ago";
  if (days < 60) return `${Math.floor(days / 7)} weeks ago`;
  return `${Math.floor(days / 30)} months ago`;
}

export function LanguagesScreen({
  profile,
  onOpen,
  onSwitchProfile,
}: {
  profile: Profile;
  onOpen: (l: Language) => void;
  onSwitchProfile: () => void;
}) {
  const [languages, setLanguages] = useState<StartedLanguage[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [adding, setAdding] = useState(false);

  useEffect(() => {
    fetch(`/api/languages?profile=${encodeURIComponent(profile.id)}`)
      .then(async (r) => {
        const data = await r.json();
        if (!r.ok) throw new Error(data.error ?? "Couldn't load the languages");
        setLanguages(data.languages);
      })
      .catch((e) => setError(e.message));
  }, [profile.id]);

  const add = async (language: Language) => {
    const response = await fetch("/api/languages", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ profile: profile.id, language }),
    });
    if (!response.ok) throw new Error((await response.json().catch(() => ({}))).error ?? "Couldn't add the language");
    onOpen(language);
  };

  return (
    <div className="screen">
      <header className="top">
        <div className="avatar small">{profile.name.charAt(0).toUpperCase()}</div>
        <div className="grow">
          <h1>{profile.name}</h1>
          <div className="hint">Pick a language to practise</div>
        </div>
        <button className="btn text" onClick={onSwitchProfile}>
          Switch
        </button>
      </header>
      {error && <div className="error-text pad">{error}</div>}
      {languages == null && !error && <div className="hint pad">Loading…</div>}
      <div className="grid">
        {languages?.map((l) => (
          <button key={l.code} className="card" onClick={() => onOpen(l)}>
            <div className="card-title">{l.name}</div>
            {l.nativeName && l.nativeName !== l.name && <div className="sub">{l.nativeName}</div>}
            <div className="hint small">{lastPractised(l.lastPractised)}</div>
          </button>
        ))}
        {languages != null && (
          <button className="card add" onClick={() => setAdding(true)} aria-label="Add a language">
            <div className="plus">+</div>
            <div className="card-title">Add language</div>
          </button>
        )}
      </div>
      {adding && (
        <AddLanguageDialog
          existing={languages?.map((l) => l.code) ?? []}
          onCancel={() => setAdding(false)}
          onAdd={async (l) => {
            await add(l);
            setAdding(false);
          }}
        />
      )}
    </div>
  );
}

function AddLanguageDialog({
  existing,
  onCancel,
  onAdd,
}: {
  existing: string[];
  onCancel: () => void;
  onAdd: (l: Language) => Promise<void>;
}) {
  const [name, setName] = useState("");
  const [error, setError] = useState<string | null>(null);
  const suggestions = suggestedLanguages.filter((l) => !existing.includes(l.code));
  const pick = async (l: Language) => {
    try {
      await onAdd(l);
    } catch (e) {
      setError((e as Error).message);
    }
  };
  return (
    <div className="backdrop" onClick={onCancel}>
      <div className="dialog" onClick={(e) => e.stopPropagation()}>
        <h2>Add a language</h2>
        <form
          onSubmit={(e) => {
            e.preventDefault();
            if (name.trim()) pick(languageFromName(name));
          }}
        >
          <div className="row">
            <input className="field grow" autoFocus placeholder="Any language, e.g. Welsh" value={name} onChange={(e) => setName(e.target.value)} />
            <button className="btn filled" disabled={!name.trim()}>
              Add
            </button>
          </div>
        </form>
        <div className="hint">Or pick one:</div>
        <div className="chips scroll">
          {suggestions.map((l) => (
            <button key={l.code} className="chip" onClick={() => pick(l)}>
              {l.name}
            </button>
          ))}
        </div>
        {error && <div className="error-text">{error}</div>}
        <div className="row end">
          <button className="btn text" onClick={onCancel}>
            Cancel
          </button>
        </div>
      </div>
    </div>
  );
}
