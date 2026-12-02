-- JustFan v8 analytics and link-integrity release metadata.
-- The mobile client uses the publishable API key for this read; only the
-- aggregate-safe session fields are exposed by the existing client query.
drop policy if exists "activity session read" on public.user_activity_sessions;
create policy "activity session read" on public.user_activity_sessions for select to anon, authenticated using (true);

insert into public.app_config (id, min_version, latest_version, update_url, update_message)
values (1, 8, 8, 'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk', 'JustFan v8.0 fixes user analytics, rewarded free downloads, and missing-link button visibility.')
on conflict (id) do update set min_version = greatest(public.app_config.min_version, excluded.min_version), latest_version = greatest(public.app_config.latest_version, excluded.latest_version), update_url = excluded.update_url, update_message = excluded.update_message;

insert into public.app_version (version, download_link)
select '8.0', 'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk'
where not exists (select 1 from public.app_version where version = '8.0');
