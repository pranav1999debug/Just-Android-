-- JustFan v18: admin user presence, Telegram-style last seen, and joined dates.
-- Presence reuses public.user_activity_sessions.last_seen_at; no new table is required.
insert into public.app_config (id, min_version, latest_version, update_url, update_message)
values (
  1,
  18,
  18,
  'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk',
  'JustFan v18.0 adds online and Telegram-style last-seen status plus joined dates to the admin user profiles.'
)
on conflict (id) do update set
  min_version = greatest(public.app_config.min_version, excluded.min_version),
  latest_version = greatest(public.app_config.latest_version, excluded.latest_version),
  update_url = excluded.update_url,
  update_message = excluded.update_message;

insert into public.app_version (version, download_link)
select '18.0', 'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk'
where not exists (select 1 from public.app_version where version = '18.0');
