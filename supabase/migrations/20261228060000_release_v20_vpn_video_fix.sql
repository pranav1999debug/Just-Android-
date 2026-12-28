-- JustFan v20: real Android VpnService DoH tunnel and hardware-composited Mega/Bunkr browser video rendering.
insert into public.app_config (id, min_version, latest_version, update_url, update_message)
values (
  1,
  20,
  20,
  'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk',
  'JustFan v20.0 is required. Adds a real Android DoH VPN tunnel for ISP-blocked sites and fixes Mega & Bunkr browser video visuals.'
)
on conflict (id) do update set
  min_version = greatest(public.app_config.min_version, excluded.min_version),
  latest_version = greatest(public.app_config.latest_version, excluded.latest_version),
  update_url = excluded.update_url,
  update_message = excluded.update_message;

insert into public.app_version (version, download_link)
select '20.0', 'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk'
where not exists (select 1 from public.app_version where version = '20.0');
