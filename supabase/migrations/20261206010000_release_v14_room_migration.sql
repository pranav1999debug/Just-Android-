-- JustFan v14: preserve local Room data while fixing the v13 startup schema crash.
insert into public.app_config (id, min_version, latest_version, update_url, update_message)
values (
  1,
  14,
  14,
  'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk',
  'JustFan v14.0 fixes startup crashes on existing installs and preserves offline data during upgrade.'
)
on conflict (id) do update set
  min_version = greatest(public.app_config.min_version, excluded.min_version),
  latest_version = greatest(public.app_config.latest_version, excluded.latest_version),
  update_url = excluded.update_url,
  update_message = excluded.update_message;

insert into public.app_version (version, download_link)
select '14.0', 'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk'
where not exists (select 1 from public.app_version where version = '14.0');
