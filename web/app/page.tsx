"use client";
// Parley on the web: password → profile → language → chat.
// The chosen profile and the mute setting are remembered in this browser.
import { useEffect, useState } from "react";
import { Chat } from "@/components/Chat";
import { LanguagesScreen, LoginScreen, ProfilesScreen, type Profile } from "@/components/Screens";
import type { Language } from "@/lib/languages";

const PROFILE_KEY = "parley.profile";
const READ_ALOUD_KEY = "parley.readAloud";

function load<T>(key: string, fallback: T): T {
  try {
    const value = localStorage.getItem(key);
    return value == null ? fallback : (JSON.parse(value) as T);
  } catch {
    return fallback;
  }
}

function store(key: string, value: unknown) {
  try {
    if (value == null) localStorage.removeItem(key);
    else localStorage.setItem(key, JSON.stringify(value));
  } catch {}
}

export default function Home() {
  const [loggedIn, setLoggedIn] = useState<boolean | null>(null);
  const [serverError, setServerError] = useState<string | null>(null);
  const [profile, setProfile] = useState<Profile | null>(null);
  const [language, setLanguage] = useState<Language | null>(null);
  const [readAloud, setReadAloud] = useState(true);

  useEffect(() => {
    setProfile(load<Profile | null>(PROFILE_KEY, null));
    setReadAloud(load(READ_ALOUD_KEY, true));
    fetch("/api/login")
      .then(async (r) => {
        const data = await r.json();
        if (data.error) setServerError(data.error);
        setLoggedIn(!!data.loggedIn);
      })
      .catch(() => setLoggedIn(false));
  }, []);

  const chooseProfile = (p: Profile | null) => {
    setProfile(p);
    store(PROFILE_KEY, p);
  };

  if (serverError) {
    return (
      <div className="screen centered">
        <h1>Parley isn&apos;t set up yet</h1>
        <p className="error-text">{serverError}</p>
      </div>
    );
  }
  if (loggedIn == null) return <div className="screen centered hint">Loading…</div>;
  if (!loggedIn) return <LoginScreen onLoggedIn={() => setLoggedIn(true)} />;

  if (!profile) {
    return (
      <ProfilesScreen
        onSelect={chooseProfile}
        onLogout={async () => {
          await fetch("/api/logout", { method: "POST" });
          setLoggedIn(false);
        }}
      />
    );
  }

  if (!language) {
    return <LanguagesScreen profile={profile} onOpen={setLanguage} onSwitchProfile={() => chooseProfile(null)} />;
  }

  return (
    <Chat
      key={`${profile.id}-${language.code}`}
      profile={profile.id}
      language={language}
      readAloud={readAloud}
      onToggleReadAloud={() => {
        setReadAloud(!readAloud);
        store(READ_ALOUD_KEY, !readAloud);
      }}
      onBack={() => setLanguage(null)}
    />
  );
}
