-- JustFan v15: forwarding controls, Mega routing, and glass UI release gate.
alter table if exists public.posts
  add column if not exists forward_to_buffer boolean not null default true;

create or replace function public.notify_telegram_new_post()
returns trigger
language plpgsql
security definer
set search_path = public, extensions, net
as $function$
declare
  jwt_role text;
begin
  if not coalesce(new.forward_to_telegram, false) then
    return new;
  end if;
  jwt_role := coalesce(
    nullif(current_setting('request.jwt.claim.role', true), ''),
    nullif(current_setting('request.jwt.claims', true), '')::jsonb ->> 'role'
  );
  if jwt_role = 'service_role' then
    return new;
  end if;
  perform net.http_post(
    url := 'https://zlboyxbqppoimhhbvrax.supabase.co/functions/v1/post-to-telegram',
    headers := jsonb_build_object('Content-Type', 'application/json'),
    body := jsonb_build_object('id', new.id),
    timeout_milliseconds := 10000
  );
  return new;
exception when others then
  return new;
end;
$function$;

create or replace function public.notify_new_post_hook()
returns trigger
language plpgsql
security definer
set search_path = public, extensions, net
as $function$
declare
  jwt_role text;
  s text;
begin
  if not coalesce(new.forward_to_buffer, true) then
    return new;
  end if;
  jwt_role := coalesce(
    nullif(current_setting('request.jwt.claim.role', true), ''),
    nullif(current_setting('request.jwt.claims', true), '')::jsonb ->> 'role'
  );
  if jwt_role = 'service_role' then
    return new;
  end if;
  select value into s from public.app_secrets where name = 'notify_trigger_secret';
  perform net.http_post(
    url := 'https://zlboyxbqppoimhhbvrax.supabase.co/functions/v1/notify-new-post',
    headers := jsonb_build_object('Content-Type', 'application/json', 'x-trigger-secret', coalesce(s, '')),
    body := jsonb_build_object('id', new.id),
    timeout_milliseconds := 10000
  );
  return new;
exception when others then
  return new;
end;
$function$;

insert into public.app_config (id, min_version, latest_version, update_url, update_message)
values (
  1,
  15,
  15,
  'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk',
  'JustFan v15.0 fixes forwarding controls, Mega playback routing, and adds real Haze glass surfaces.'
)
on conflict (id) do update set
  min_version = greatest(public.app_config.min_version, excluded.min_version),
  latest_version = greatest(public.app_config.latest_version, excluded.latest_version),
  update_url = excluded.update_url,
  update_message = excluded.update_message;

insert into public.app_version (version, download_link)
select '15.0', 'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk'
where not exists (select 1 from public.app_version where version = '15.0');
