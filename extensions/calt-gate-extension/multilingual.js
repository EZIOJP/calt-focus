// Browser-local language inference plus contextual, mixed-language page signals.
// No individual language, generic anatomy term or single mention can lock a page.
(function (scope) {
  const rules = [
    ["hi", /पोर्न(?:ोग्राफी)?|अश्लील\s*(?:वीडियो|फिल्म)|सेक्स\s*वीडियो/gu, /मुफ्त|मुफ़्त|फ्री|देखें|डाउनलोड|लाइव/u, /रोक|ब्लॉक|बचाव|लत|शिक्षा|समाचार/u],
    ["bn", /পর্ন|অশ্লীল ভিডিও|সেক্স ভিডিও/gu, /ফ্রি|দেখুন|ডাউনলোড/u, /বন্ধ|শিক্ষা|আসক্তি/u],
    ["ta", /ஆபாச(?:ப்)?\s*(?:பட|வீடியோ)|செக்ஸ் வீடியோ/gu, /இலவச|பார்க்க|பதிவிறக்க/u, /தடுக்க|கல்வி/u],
    ["te", /పోర్న్|శృంగార వీడియో|సెక్స్ వీడియో/gu, /ఉచిత|చూడండి|డౌన్లోడ్/u, /నిరోధ|విద్య/u],
    ["ar", /إباحي[ةه]?|اباحي[ةه]?|أفلام جنسي[ةه]|سكس/gu, /مجانا|مجاني|مشاهد|تحميل/u, /حظر|علاج|تعليم|إدمان/u],
    ["ru", /порн(?:о|ографи\p{L}*)|секс видео/gu, /бесплат|смотреть|скачать/u, /блокир|зависим|исследован/u],
    ["zh", /成人视频|色情视频|成人影片|色情影片|成人视频|成人視頻/gu, /免费|免費|观看|觀看|下载|下載/u, /屏蔽|教育|研究|过滤|過濾/u],
    ["ja", /アダルト動画|エロ動画|ポルノ動画/gu, /無料|視聴|ダウンロード/u, /ブロック|教育|依存/u],
    ["ko", /포르노|성인동영상|야동/gu, /무료|보기|다운로드/u, /차단|중독|교육/u],
    ["es", /\bporno(?:grafía)?\b|vídeos? sexuales/gu, /gratis|descargar|ver ahora|en vivo/u, /bloque|adicción|educación|investigación/u],
    ["pt", /\bporn[oô](?:grafia)?\b|vídeos? eróticos/gu, /grátis|assistir|baixar/u, /bloque|vício|educação/u],
    ["fr", /\bporno(?:graphie)?\b|films? pour adultes/gu, /gratuit|regarder|télécharger/u, /bloqu|addiction|éducation/u],
    ["de", /\bpornos?\b|pornografie|sexvideos?/gu, /kostenlos|anschauen|herunterladen/u, /sperren|blockier|sucht|aufklärung/u],
    ["en", /\bporn(?:ography)?\b|\bxxx videos?\b|\badult videos?\b/gu, /\b(free|stream|watch now|download|muft|dekho)\b/u, /\b(block\w*|filter\w*|addiction|education|research|recovery|news|prevention)\b/u],
  ];
  function classify(text, language) {
    const hay = String(text).slice(0,9000).normalize("NFKC").toLowerCase()
      .replace(/[\u200b-\u200f\ufeff]/g,"").replace(/\s+/gu," ");
    const primary = String(language || "und").split("-")[0].toLowerCase();
    const ordered = rules.filter(r=>r[0]===primary).concat(rules.filter(r=>r[0]!==primary));
    for (const [lang,terms,offer,safe] of ordered) {
      let count=0, intent=false;
      for (const m of hay.matchAll(terms)) {
        const context=hay.slice(Math.max(0,m.index-90),m.index+m[0].length+90);
        if (safe.test(context) || /\b(blocking|filtering|education|research|addiction|parental controls)\b/u.test(context)) continue;
        if (offer.test(context)) intent=true;
        if (++count>=2 && intent) return {lang,term:m[0],score:28};
      }
    }
    return null;
  }
  scope.caltTextSignal = classify;
})(globalThis);
