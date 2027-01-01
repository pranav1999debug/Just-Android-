-- JustFan v21: server-side immediate OneSignal post delivery, admin preview tracking,
-- and skill-guided caption generation release gate.

create or replace function public.notify_onesignal_post_v21()
returns trigger
language plpgsql
security definer
set search_path = public, extensions, net
as $function$
declare
  trigger_secret text;
begin
  select value into trigger_secret
  from public.app_secrets
  where name = 'notify_trigger_secret';

  perform net.http_post(
    url := 'https://zlboyxbqppoimhhbvrax.supabase.co/functions/v1/notify-onesignal-post',
    headers := jsonb_build_object(
      'Content-Type', 'application/json',
      'x-trigger-secret', coalesce(trigger_secret, '')
    ),
    body := jsonb_build_object(
      'id', new.id,
      'event_type', case when tg_op = 'INSERT' then 'post_created' else 'post_edited' end
    ),
    timeout_milliseconds := 10000
  );
  return new;
exception when others then
  -- Never block a post write if the notification provider is unavailable.
  return new;
end;
$function$;

drop trigger if exists posts_notify_onesignal_v21 on public.posts;
create trigger posts_notify_onesignal_v21
after insert or update of title, description, image_url, link_url, premium_link_url, direct_link_url
on public.posts
for each row execute function public.notify_onesignal_post_v21();

insert into public.app_config (id, min_version, latest_version, update_url, update_message)
values (
  1, 21, 21,
  'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk',
  'JustFan v21.0 fixes immediate OneSignal delivery, admin post click tracking, and skill-guided captions.'
)
on conflict (id) do update set
  min_version = greatest(public.app_config.min_version, excluded.min_version),
  latest_version = greatest(public.app_config.latest_version, excluded.latest_version),
  update_url = excluded.update_url,
  update_message = excluded.update_message;

insert into public.app_version (version, download_link)
select '21.0', 'https://github.com/pranav1999debug/Just-Android-/releases/latest/download/app-debug.apk'
where not exists (select 1 from public.app_version where version = '21.0');
