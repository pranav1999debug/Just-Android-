-- JustFan v12: Premium links open directly for every user; Direct remains Pro/Legendary gated.
insert into public.app_config (id, min_version, latest_version, update_url, update_message)
values (
  1,
  12,
  12,
  'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk',
  'JustFan v12.0 adds the polished dark/gold interface and opens Premium links directly without a wait or payment redirect.'
)
on conflict (id) do update set
  min_version = greatest(public.app_config.min_version, excluded.min_version),
  latest_version = greatest(public.app_config.latest_version, excluded.latest_version),
  update_url = excluded.update_url,
  update_message = excluded.update_message;

insert into public.app_version (version, download_link)
select '12.0', 'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk'
where not exists (select 1 from public.app_version where version = '12.0');
