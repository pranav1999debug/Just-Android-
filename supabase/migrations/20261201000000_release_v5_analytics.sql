-- JustFan v5 release metadata and privacy-aware active-session analytics.
-- Country is supplied by the client device locale only; no IP/geolocation is stored.
create table if not exists public.user_activity_sessions (
  id uuid primary key default gen_random_uuid(),
  user_id uuid,
  device_id text not null,
  user_email text,
  country_code text,
  last_seen_at timestamptz not null default now(),
  session_started_at timestamptz not null default now(),
  created_at timestamptz not null default now(),
  unique(device_id)
);
alter table public.user_activity_sessions enable row level security;
drop policy if exists "activity session read" on public.user_activity_sessions;
create policy "activity session read" on public.user_activity_sessions for select to authenticated using (true);
drop policy if exists "activity session upsert" on public.user_activity_sessions;
create policy "activity session upsert" on public.user_activity_sessions for insert to anon, authenticated with check (true);
drop policy if exists "activity session update" on public.user_activity_sessions;
create policy "activity session update" on public.user_activity_sessions for update to anon, authenticated using (true) with check (true);
create index if not exists user_activity_sessions_last_seen_idx on public.user_activity_sessions(last_seen_at desc);
create index if not exists user_activity_sessions_country_idx on public.user_activity_sessions(country_code);

insert into public.app_config (id, min_version, latest_version, update_url, update_message)
values (1, 5, 5, 'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk', 'JustFan v5.0 is available. Install in-place to keep your login and app data.')
on conflict (id) do update set min_version = greatest(public.app_config.min_version, excluded.min_version), latest_version = greatest(public.app_config.latest_version, excluded.latest_version), update_url = excluded.update_url, update_message = excluded.update_message;
insert into public.app_version (version, download_link)
select '5.0', 'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk'
where not exists (select 1 from public.app_version where version = '5.0');
