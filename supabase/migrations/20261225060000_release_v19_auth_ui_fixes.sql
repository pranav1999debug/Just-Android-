-- JustFan v19: persistent Google OAuth session refresh for uploads, search bar layout fix, and unmasked admin alerts.
insert into public.app_config (id, min_version, latest_version, update_url, update_message)
values (
  1,
  19,
  19,
  'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk',
  'JustFan v19.0 is required. Fixes Google login session persistence for uploads, search bar layout, and admin alerts.'
)
on conflict (id) do update set
  min_version = greatest(public.app_config.min_version, excluded.min_version),
  latest_version = greatest(public.app_config.latest_version, excluded.latest_version),
  update_url = excluded.update_url,
  update_message = excluded.update_message;

insert into public.app_version (version, download_link)
select '19.0', 'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk'
where not exists (select 1 from public.app_version where version = '19.0');
