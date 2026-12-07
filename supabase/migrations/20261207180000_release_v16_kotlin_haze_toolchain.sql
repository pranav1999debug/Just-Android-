-- JustFan v16: Kotlin/Haze-compatible build release gate.
insert into public.app_config (id, min_version, latest_version, update_url, update_message)
values (
  1,
  16,
  16,
  'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk',
  'JustFan v16.0 aligns the Android build toolchain with the real Haze glass UI without changing user data.'
)
on conflict (id) do update set
  min_version = greatest(public.app_config.min_version, excluded.min_version),
  latest_version = greatest(public.app_config.latest_version, excluded.latest_version),
  update_url = excluded.update_url,
  update_message = excluded.update_message;

insert into public.app_version (version, download_link)
select '16.0', 'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk'
where not exists (select 1 from public.app_version where version = '16.0');
