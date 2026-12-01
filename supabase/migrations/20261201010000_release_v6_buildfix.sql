-- JustFan v6 build-fix release metadata.
-- Keeps the database update gate aligned with the Android version increment.
insert into public.app_config (id, min_version, latest_version, update_url, update_message)
values (1, 6, 6, 'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk', 'JustFan v6.0 is available. Install in-place to keep your login and app data.')
on conflict (id) do update set min_version = greatest(public.app_config.min_version, excluded.min_version), latest_version = greatest(public.app_config.latest_version, excluded.latest_version), update_url = excluded.update_url, update_message = excluded.update_message;

insert into public.app_version (version, download_link)
select '6.0', 'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk'
where not exists (select 1 from public.app_version where version = '6.0');
