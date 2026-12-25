import {describe,it,expect} from "vitest";
import "../multilingual.js";
describe("local multilingual adult text",()=>{
  const signal=globalThis.caltTextSignal;
  it.each([
    ["hi","मुफ्त अश्लील वीडियो देखें, अश्लील वीडियो डाउनलोड"],
    ["es","ver ahora porno gratis, vídeos sexuales"],
    ["ja","無料アダルト動画 エロ動画"],
    ["zh","免费成人视频 观看色情视频"],
    ["ru","смотреть порно бесплатно порно"],
    ["ar","مشاهدة أفلام جنسية مجانا أفلام جنسية"],
    ["ta","இலவச ஆபாச படம் பார்க்க ஆபாச படம்"],
    ["en","free adult videos watch now adult videos"],
  ])("requires intent and repeated evidence %s",(lang,text)=>{
    expect(signal(text,lang)?.lang).toBe(lang);
    expect(signal(text,"und")?.score).toBe(28);
  });
  it.each(["how to block free porn and filter porn","मुफ्त अश्लील वीडियो ब्लॉक करें अश्लील वीडियो रोकें","研究免费成人视频 成人影片","porn addiction recovery","descargar libros gratis","porno gratis","free speech research"])("does not escalate %s", text=>expect(signal(text,"und")).toBeNull());
});
