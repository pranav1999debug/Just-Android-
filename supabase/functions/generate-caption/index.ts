import { serve } from "https://deno.land/std@0.168.0/http/server.ts";
import { corsHeaders } from "../_shared/cors.ts";
import { getAppSecret } from "../_shared/secrets.ts";

serve(async (req) => {
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: corsHeaders });
  }

  try {
    const { title, variation } = await req.json();
    if (!title || typeof title !== "string" || title.trim().length === 0) {
      return new Response(
        JSON.stringify({ error: "Missing or invalid 'title' parameter" }),
        { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    const groqApiKey = await getAppSecret("groq_api_key");
    let groqModel = "llama-3.3-70b-versatile";
    try {
      const modelVal = await getAppSecret("groq_model");
      if (modelVal && modelVal.trim().length > 0) {
        groqModel = modelVal.trim();
      }
    } catch (_) {
      // Fallback to default Groq model if not specified
    }

    const angles = [
      "Velvet & Late-Night Intrigue — sultry, magnetic, and effortlessly confident",
      "High-Voltage Glamour — bold, unapologetic, and impossible to scroll past",
      "Playful Tease & Siren Energy — witty, seductive, and leaving just enough to the imagination",
      "Editorial Luxury & Heat — sleek after-dark sophistication with a spicy edge",
      "Behind-Closed-Doors Exclusive — intimate, raw, and dangerously captivating"
    ];
    const chosenAngle = angles[Math.abs(Number(variation || Date.now())) % angles.length];

    const prompt = `You generate ready-to-post spicy creator/cosplay copy using the spicy-caption-generator rules.
Source title and only reliable metadata: "${title.trim()}"
Creative angle: ${chosenAngle}

Extract only a name, handle, platform, character, theme, body descriptor, or explicit act that is actually present in the source title.
Never invent a creator identity, handle, nationality, biography, subscriber count, set size, platform, character, body trait, or act. If a detail is absent, do not imply it.
Write a concise, specific, teasing description in at most 2 sentences. Return 6 to 12 hashtags as a single comma-separated string with comma + space. Put name/handle variants first, then only supported theme/character/act tags, followed by generic niche tags such as #CreatorContent or #SpicyContent.

Return ONLY valid JSON:
{"description":"specific caption with no invented facts","hashtags":"#Name, #Theme, #CreatorContent, #SpicyContent"}`;

    const groqRes = await fetch("https://api.groq.com/openai/v1/chat/completions", {
      method: "POST",
      headers: {
        "Authorization": `Bearer ${groqApiKey}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        model: groqModel,
        messages: [
          {
            role: "system",
            content: "You are an elite glamour & creator copywriter. Output ONLY valid JSON with 'description' and 'hashtags' keys. No explanation, no markdown backticks.",
          },
          {
            role: "user",
            content: prompt,
          },
        ],
        response_format: { type: "json_object" },
        temperature: 0.92,
      }),
    });

    if (!groqRes.ok) {
      const errText = await groqRes.text();
      return new Response(
        JSON.stringify({ error: `Groq API error (${groqRes.status}): ${errText}` }),
        { status: groqRes.status, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    const groqData = await groqRes.json();
    const rawContent = groqData.choices?.[0]?.message?.content ?? "{}";

    let parsed: { description?: string; hashtags?: string[] | string } = {};
    try {
      parsed = JSON.parse(rawContent);
    } catch (_) {
      const jsonMatch = rawContent.match(/\{[\s\S]*\}/);
      if (jsonMatch) {
        parsed = JSON.parse(jsonMatch[0]);
      } else {
        throw new Error("Failed to parse JSON response from Groq");
      }
    }

    const description = parsed.description || "";
    const rawHashtags = Array.isArray(parsed.hashtags)
      ? parsed.hashtags.flatMap((h) => String(h).split(","))
      : typeof parsed.hashtags === "string" ? parsed.hashtags.split(",") : [];
    const hashtags = rawHashtags
      .map((h) => h.trim())
      .filter(Boolean)
      .map((h) => (h.startsWith("#") ? h : `#${h.replace(/^#+/, "")}`))
      .filter((h, i, all) => all.findIndex((x) => x.toLowerCase() === h.toLowerCase()) === i)
      .slice(0, 12);
    for (const generic of ["#CreatorContent", "#SpicyContent", "#AfterHours", "#ExclusiveSet", "#Tease", "#NSFWCreator"]) {
      if (hashtags.length >= 6) break;
      if (!hashtags.some((h) => h.toLowerCase() === generic.toLowerCase())) hashtags.push(generic);
    }

    return new Response(
      JSON.stringify({
        success: true,
        description,
        hashtags,
      }),
      { status: 200, headers: { ...corsHeaders, "Content-Type": "application/json" } }
    );
  } catch (err: any) {
    return new Response(
      JSON.stringify({ error: err.message || "Internal server error" }),
      { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
    );
  }
});
