-- JustFan v13: visible autoplay, refresh-varying Discover, explicit Telegram forwarding, transparent header UI.
-- Keep the field optional so existing posts and older clients remain compatible.
alter table if exists public.posts
  add column if not exists forward_to_telegram boolean not null default false;

insert into public.app_config (id, min_version, latest_version, update_url, update_message)
values (
  1,
  13,
  13,
  'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk',
  'JustFan v13.0 improves autoplay, Discover refresh, Telegram forwarding, and the transparent branded UI.'
)
on conflict (id) do update set
  min_version = greatest(public.app_config.min_version, excluded.min_version),
  latest_version = greatest(public.app_config.latest_version, excluded.latest_version),
  update_url = excluded.update_url,
  update_message = excluded.update_message;

insert into public.app_version (version, download_link)
select '13.0', 'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk'
where not exists (select 1 from public.app_version where version = '13.0');
