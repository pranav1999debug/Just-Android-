import { getAppSecret, getServiceSupabase } from "../_shared/secrets.ts";

Deno.serve(async (req) => {
  try {
    const expectedSecret = await getAppSecret("notify_trigger_secret");
    const suppliedSecret = req.headers.get("x-trigger-secret") ?? "";
    if (!expectedSecret || suppliedSecret !== expectedSecret) {
      return new Response(JSON.stringify({ error: "Unauthorized trigger" }), { status: 401 });
    }

    const body = await req.json();
    const postId = String(body.id ?? "").trim();
    const eventType = String(body.event_type ?? "post_created").trim();
    if (!postId) {
      return new Response(JSON.stringify({ error: "Missing post id" }), { status: 400 });
    }

    const supabase = getServiceSupabase();
    const { data: post, error: postError } = await supabase
      .from("posts")
      .select("id,title,author,is_free,image_url")
      .eq("id", postId)
      .limit(1)
      .maybeSingle();
    if (postError) throw postError;
    if (!post) return new Response(JSON.stringify({ skipped: true, reason: "Post not found" }), { status: 200 });

    const oneSignalKey = await getAppSecret("onesignal_rest_api_key");
    const title = eventType === "post_edited" ? `✨ Updated Gallery: ${post.title}` : `🔥 New Post: ${post.title}`;
    const message = eventType === "post_edited"
      ? `${post.title} was just updated with fresh content — Tap to open!`
      : `By ${post.author || "JustFan Creator"} (${post.is_free ? "Free Gallery" : "VIP Exclusive"}) — Tap to view in JUSTFAN!`;
    const postUrl = `https://onlyforjustfans.netlify.app/post/${post.id}`;

    const response = await fetch("https://onesignal.com/api/v1/notifications", {
      method: "POST",
      headers: {
        "Authorization": oneSignalKey.startsWith("Key ") ? oneSignalKey : `Key ${oneSignalKey}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        app_id: "1fbba4bb-4446-4bae-829d-36a74cd95adb",
        target_channel: "push",
        included_segments: ["Subscribed Users", "Total Subscriptions"],
        headings: { en: title },
        contents: { en: message },
        priority: 10,
        ttl: 259200,
        web_url: postUrl,
        data: {
          type: eventType,
          trigger: eventType,
          target_screen: "post_detail",
          post_id: post.id,
          post_url: postUrl,
        },
        ...(post.image_url && !String(post.image_url).toLowerCase().endsWith(".mp4")
          ? { big_picture: post.image_url, chrome_web_image: post.image_url }
          : {}),
      }),
    });

    const responseText = await response.text();
    if (!response.ok) {
      console.error("OneSignal API error", response.status, responseText);
      return new Response(JSON.stringify({ error: responseText }), { status: 502 });
    }
    return new Response(JSON.stringify({ success: true, provider: JSON.parse(responseText) }), { status: 200 });
  } catch (error) {
    console.error("notify-onesignal-post failed", error);
    return new Response(JSON.stringify({ error: error instanceof Error ? error.message : String(error) }), { status: 500 });
  }
});
