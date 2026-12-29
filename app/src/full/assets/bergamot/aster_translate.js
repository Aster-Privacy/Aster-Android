//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the GNU Affero General Public License as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// GNU Affero General Public License for more details.
//
// You should have received a copy of the GNU Affero General Public License
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//

const MODEL_BASE = "/models/bergamot/v1";
const WORKER_URL = "/bergamot/translator-worker.js";
const PIVOT_LANGUAGE = "en";
const MODEL_VERSION = "v1";
const ROOT_ID = "m";
const TRANSLATED_MARKER_ATTR = "data-aster-translated";
const MIN_DETECTION_LENGTH = 40;
const MIN_DETECTION_CONFIDENCE = 0.62;
const MIN_STOPWORD_HIT_RATE = 0.04;
const MIN_STOPWORD_HITS = 2;
const SCRIPT_CONFIDENCE = 0.95;
const SCRIPT_SHARE_THRESHOLD = 0.1;
const MIN_SCRIPT_DETECTION_LENGTH = 12;
const PART_SCRIPT_SHARE_THRESHOLD = 0.3;
const MIN_PART_CONFIDENCE = 0.8;
const MIN_KEPT_CONFIDENCE = 0.95;
const MAX_PENDING_PART_LENGTH = 400;
const MIN_FOREIGN_SHARE = 0.2;
const MIN_FOREIGN_LENGTH = 60;
const SUBSTANTIAL_FOREIGN_LENGTH = 400;
const MIN_TRANSLATABLE_LENGTH = 2;

const SUPPORTED_LANGUAGES = [
  "ar", "de", "en", "es", "fr", "it", "ja", "ko", "nl", "pl", "pt", "ru", "tr", "zh",
];
const RTL_LANGUAGES = ["ar"];

function bridge() {
  return typeof window !== "undefined" ? window.AsterTranslateBridge : undefined;
}

function post(method, payload) {
  const b = bridge();
  if (!b || typeof b[method] !== "function") return;
  try { b[method](JSON.stringify(payload)); } catch (e) { return; }
}

function post_status(payload) { post("on_status", payload); }

function post_detect(payload) { post("on_detect", payload); }

function post_result(payload) { post("on_result", payload); }

function with_id(payload, request_id) {
  if (typeof request_id === "string" && request_id.length > 0) payload.id = request_id;
  return payload;
}

function normalize_language(value) {
  if (!value) return null;
  const base = String(value).trim().toLowerCase().split(/[-_]/)[0];
  if (!base) return null;
  return SUPPORTED_LANGUAGES.indexOf(base) >= 0 ? base : null;
}

function direction_for(language) {
  return RTL_LANGUAGES.indexOf(language) >= 0 ? "rtl" : "ltr";
}

const QUOTE_LINE = /^\s*(?:>|\|)+.*$/gm;
const SIGNATURE_BLOCK = /\n--\s*\n[\s\S]*$/;
const URL_OR_EMAIL = /(?:https?:\/\/|www\.)\S+|[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g;

function remove_ignored_text(text) {
  return text
    .replace(QUOTE_LINE, " ")
    .replace(SIGNATURE_BLOCK, " ")
    .replace(URL_OR_EMAIL, " ");
}

function strip_for_detection(text) {
  return remove_ignored_text(text).replace(/\s+/g, " ").trim();
}

function visible_length(text) {
  return text.replace(/\s/g, "").length;
}

const SCRIPT_TESTS = [
  { language: "ko", pattern: /[가-힯ᄀ-ᇿ㄰-㆏]/g },
  { language: "ja", pattern: /[぀-ゟ゠-ヿ]/g },
  { language: "ar", pattern: /[؀-ۿݐ-ݿﭐ-﷿]/g },
  { language: "ru", pattern: /[Ѐ-ӿ]/g },
  { language: "zh", pattern: /[一-鿿㐀-䶿]/g },
];

function detect_by_script(text, min_share) {
  const total = visible_length(text);
  if (total === 0) return null;
  for (const test of SCRIPT_TESTS) {
    test.pattern.lastIndex = 0;
    const matches = text.match(test.pattern);
    if (matches && matches.length / total >= min_share) {
      return { language: test.language, confidence: SCRIPT_CONFIDENCE };
    }
  }
  return null;
}

const STOPWORDS = {
  en: ["the", "and", "you", "your", "for", "with", "this", "that", "have", "from", "please", "will", "not", "are", "was", "been", "our", "we", "can", "if", "is", "it", "to", "of", "my", "me"],
  de: ["und", "der", "die", "das", "sie", "ist", "nicht", "mit", "für", "ein", "eine", "auf", "wir", "ihre", "haben", "bitte", "wird", "auch", "dass", "von", "ich", "den", "dem", "sich", "noch", "nur", "aber", "oder", "kann", "danke", "mich", "mir", "schon", "jetzt", "du", "dein", "deine", "wenn"],
  es: ["que", "los", "las", "una", "por", "para", "con", "del", "está", "como", "más", "pero", "este", "esta", "sus", "puede", "hemos", "gracias", "ser", "todo", "hola", "puedes", "tus", "tenemos", "nunca", "ademas", "además", "muy", "también", "tambien", "desde", "hasta", "cuando", "donde", "porque", "estamos", "somos", "tienen", "saludo", "usted", "el", "y", "qué", "sí", "cómo", "aquí", "ahora", "hay", "eso", "esto", "ya", "tengo", "tiene", "estoy", "están", "entonces", "aunque", "mucho", "mucha", "siempre", "después", "quién", "cuál", "pues", "buenas", "buenos", "saludos", "mensaje", "mensajes", "correo", "cuenta"],
  fr: ["les", "des", "une", "vous", "pour", "avec", "dans", "sur", "est", "pas", "votre", "nous", "que", "qui", "plus", "être", "cette", "sont", "merci", "par", "je", "elle", "ce", "du", "ne", "très", "bonjour", "aussi", "avez", "suis", "mon", "mes", "ai"],
  it: ["che", "non", "per", "con", "una", "sono", "questo", "come", "della", "dei", "alla", "più", "tuo", "vostro", "grazie", "essere", "anche", "nella", "delle", "gli", "il", "è", "sarà", "dalle", "alle", "nostro", "nostra", "ogni", "viene", "gentile", "cordiali", "saluti", "ciao", "questa", "siamo", "abbiamo", "molto", "tutti", "ancora", "perché", "presso"],
  nl: ["een", "het", "van", "niet", "voor", "met", "aan", "zijn", "wij", "uw", "dat", "dit", "maar", "ook", "worden", "heeft", "kunt", "bedankt", "onze", "naar", "ik", "op", "te", "om", "er", "nog", "wel", "graag", "je", "jouw", "deze", "wordt", "geen", "bent", "hebt", "wilt"],
  pl: ["nie", "jest", "się", "oraz", "dla", "przez", "jako", "tego", "które", "wszystkie", "twoje", "proszę", "można", "będzie", "jeśli", "aby", "przy", "tym", "już"],
  pt: ["que", "não", "para", "com", "uma", "por", "seu", "sua", "está", "como", "mais", "você", "isso", "pelo", "obrigado", "ser", "nós", "são", "das", "dos", "esta", "este", "todo", "pode", "os", "até", "olá", "tudo", "vou", "também", "muito", "obrigada", "seus", "suas", "ao", "às", "é", "nosso", "nossa", "vocês", "então", "hoje", "amanhã", "abraços", "em", "já", "onde", "neste", "nesta", "deste", "desta", "nisso", "vosso", "vossa", "vossos", "vossas", "agradeço", "boa", "bom", "pela", "pelos", "pelas", "foi", "tem", "têm", "há", "estou", "estão", "ainda", "agora", "depois", "lhe", "fazer", "gostaria", "desde", "porque"],
  tr: ["için", "bir", "ile", "olan", "daha", "veya", "bu", "ve", "size", "olarak", "sonra", "kadar", "üzere", "değil", "gibi", "lütfen", "sizin", "her", "çok", "var"],
};

const DISCRIMINATIVE_STOPWORDS = (function () {
  const owners = new Map();
  for (const code of Object.keys(STOPWORDS)) {
    const language = normalize_language(code);
    if (!language) continue;
    for (const word of STOPWORDS[code]) {
      owners.set(word, owners.has(word) ? null : language);
    }
  }
  const discriminative = new Map();
  owners.forEach((language, word) => {
    if (language) discriminative.set(word, language);
  });
  return discriminative;
})();

const ORTHOGRAPHY_MARKERS = [
  { language: "pt", pattern: /[ãõ]/ },
  { language: "es", pattern: /ñ/ },
];

function token_language(token) {
  const stopword = DISCRIMINATIVE_STOPWORDS.get(token);
  if (stopword) return stopword;
  for (const marker of ORTHOGRAPHY_MARKERS) {
    if (marker.pattern.test(token)) return marker.language;
  }
  return null;
}

const TOKEN_SPLIT = /[^\p{L}¿¡]+/u;
const SPANISH_OPENING_MARK = /^[¿¡]+/;
const TRAILING_WEIGHT_FLOOR = 0.35;

function position_weight(index, count) {
  if (count <= 1) return 1;
  const progress = index / (count - 1);
  return 1 - (1 - TRAILING_WEIGHT_FLOOR) * progress;
}

function detect_by_stopwords(text) {
  const entries = text
    .toLowerCase()
    .split(TOKEN_SPLIT)
    .map((raw) => {
      const token = raw.replace(SPANISH_OPENING_MARK, "");
      return { token: token, opens_spanish: token !== raw };
    })
    .filter((entry) => entry.token);
  if (entries.length < 8) return null;
  const weighted = new Map();
  const raw_hits = new Map();
  let top_raw_hits = 0;
  entries.forEach((entry, index) => {
    const language = entry.opens_spanish ? "es" : token_language(entry.token);
    if (!language) return;
    const next_raw = (raw_hits.get(language) || 0) + 1;
    raw_hits.set(language, next_raw);
    if (next_raw > top_raw_hits) top_raw_hits = next_raw;
    weighted.set(language, (weighted.get(language) || 0) + position_weight(index, entries.length));
  });
  let top_language = null;
  let top_weight = 0;
  let second_weight = 0;
  weighted.forEach((weight, language) => {
    if (weight > top_weight) {
      second_weight = top_weight;
      top_weight = weight;
      top_language = language;
    } else if (weight > second_weight) {
      second_weight = weight;
    }
  });
  if (!top_language || top_raw_hits / entries.length < MIN_STOPWORD_HIT_RATE) return null;
  if ((raw_hits.get(top_language) || 0) < MIN_STOPWORD_HITS) return null;
  return { language: top_language, confidence: top_weight / (top_weight + second_weight) };
}

function detect_language(text) {
  const stripped = strip_for_detection(text);
  if (stripped.length < MIN_SCRIPT_DETECTION_LENGTH) return null;
  if (stripped.length < MIN_DETECTION_LENGTH) return detect_by_script(stripped, PART_SCRIPT_SHARE_THRESHOLD);
  return detect_by_script(stripped, SCRIPT_SHARE_THRESHOLD) || detect_by_stopwords(stripped);
}

const KANA = /[぀-ヿ]/;
const TEXT_PART = /[^.!?。！？\n]+[.!?。！？]*/g;

function detect_part(text, has_kana) {
  const script = detect_by_script(text, PART_SCRIPT_SHARE_THRESHOLD);
  if (script) {
    return script.language === "zh" && has_kana ? { language: "ja", confidence: script.confidence } : script;
  }
  return text.length >= MIN_DETECTION_LENGTH ? detect_by_stopwords(text) : null;
}

function language_lengths(text) {
  const has_kana = KANA.test(text);
  const lengths = new Map();
  let pending = "";
  const claim = (part) => {
    const result = detect_part(part, has_kana);
    if (!result || result.confidence < MIN_PART_CONFIDENCE) return false;
    lengths.set(result.language, (lengths.get(result.language) || 0) + visible_length(part));
    return true;
  };
  for (const raw of text.match(TEXT_PART) || []) {
    const part = raw.trim();
    if (!part) continue;
    if (claim(part)) { pending = ""; continue; }
    pending = pending ? pending + " " + part : part;
    if (pending !== part && claim(pending)) pending = "";
    if (pending.length > MAX_PENDING_PART_LENGTH) pending = "";
  }
  return lengths;
}

function detect_foreign_part(text, accepted) {
  const cleaned = remove_ignored_text(text);
  const total = visible_length(cleaned);
  let language = null;
  let longest = 0;
  language_lengths(cleaned).forEach((length, candidate) => {
    if (accepted.indexOf(candidate) >= 0 || length <= longest) return;
    language = candidate;
    longest = length;
  });
  const is_script = SCRIPT_TESTS.some((test) => test.language === language);
  if (!language || longest < (is_script ? MIN_SCRIPT_DETECTION_LENGTH : MIN_FOREIGN_LENGTH)) return null;
  if (longest / total < MIN_FOREIGN_SHARE && longest < SUBSTANTIAL_FOREIGN_LENGTH) return null;
  return { language: language, confidence: MIN_PART_CONFIDENCE };
}

function detect_unaccepted_language(text, accepted) {
  const result = detect_language(text);
  if (result && result.confidence >= MIN_DETECTION_CONFIDENCE && accepted.indexOf(result.language) < 0) return result;
  return detect_foreign_part(text, accepted);
}

function kept_segments(segments, from) {
  const has_kana = from !== "zh" && (from === "ja" || segments.some((segment) => KANA.test(segment)));
  const known = segments.map((segment) => {
    const result = detect_part(segment.trim(), has_kana);
    return result && result.confidence >= MIN_KEPT_CONFIDENCE ? result.language : null;
  });
  const following = known.slice();
  for (let index = following.length - 2; index >= 0; index -= 1) {
    if (!following[index]) following[index] = following[index + 1];
  }
  let previous = null;
  return known.map((language, index) => {
    if (language) previous = language;
    const resolved = language || (previous === following[index] ? previous : null);
    return resolved !== null && resolved !== from;
  });
}

async function translate_foreign_segments(translator, segments, from, to, on_progress) {
  const kept = kept_segments(segments, from);
  const pending = segments.filter((segment, index) => !kept[index]);
  if (pending.length === 0) return segments.slice();
  const translated = await translate_segments(translator, pending, from, to, on_progress);
  if (translated.length !== pending.length) return [];
  let cursor = 0;
  return segments.map((segment, index) => (kept[index] ? segment : translated[cursor++]));
}

const URL_PATTERN = "(?:https?:\\/\\/|www\\.)[^\\s<>()\\[\\]]+";
const EMAIL_PATTERN = "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}";
const BASE64_PATTERN = "[A-Za-z0-9+/]{24,}={0,2}";
const CURRENCY_PATTERN = "(?:[$\\u20ac\\u00a3\\u00a5\\u20bd\\u20a9\\u20b9]\\s?\\d[\\d.,]*|\\d[\\d.,]*\\s?(?:USD|EUR|GBP|JPY|CHF|CAD|AUD|SEK|NOK|DKK|PLN|RUB|TRY|CNY|KRW))";
const ISO_DATE_PATTERN = "\\d{4}-\\d{2}-\\d{2}(?:[T ]\\d{2}:\\d{2}(?::\\d{2})?)?";
const NUMERIC_DATE_PATTERN = "\\d{1,2}[\\/.\\-]\\d{1,2}[\\/.\\-]\\d{2,4}";
const TIME_PATTERN = "\\d{1,2}:\\d{2}(?::\\d{2})?\\s?(?:[AaPp]\\.?[Mm]\\.?)?";
const PHONE_PATTERN = "\\+?\\d[\\d\\s().-]{7,}\\d";
const ORDER_ID_PATTERN = "#?\\b[A-Z0-9]{2,}(?:-[A-Z0-9]{2,}){1,}\\b";
const TRACKING_PATTERN = "\\b(?=[A-Z0-9]*\\d)[A-Z0-9]{8,}\\b";
const CODE_PATTERN = "\\b\\d{4,10}\\b";

const PROTECTED_PATTERN = new RegExp([
  URL_PATTERN, EMAIL_PATTERN, ISO_DATE_PATTERN, NUMERIC_DATE_PATTERN, CURRENCY_PATTERN,
  TIME_PATTERN, PHONE_PATTERN, BASE64_PATTERN, ORDER_ID_PATTERN, TRACKING_PATTERN, CODE_PATTERN,
].join("|"), "g");

const TOKEN_PREFIX = "ZQX";
const TOKEN_SUFFIX = "QZX";
const TOKEN_PATTERN = /ZQX\s*([A-Za-z]{1,4})\s*QZX/gi;

function index_to_letters(index) {
  let value = index + 1;
  let out = "";
  while (value > 0) {
    const remainder = (value - 1) % 26;
    out = String.fromCharCode(65 + remainder) + out;
    value = Math.floor((value - 1) / 26);
  }
  return out;
}

function letters_to_index(letters) {
  let value = 0;
  for (const character of letters.toUpperCase()) {
    value = value * 26 + (character.charCodeAt(0) - 64);
  }
  return value - 1;
}

function token_for(index) {
  return TOKEN_PREFIX + index_to_letters(index) + TOKEN_SUFFIX;
}

function protect_entities(text) {
  const entities = [];
  const masked = text.replace(PROTECTED_PATTERN, (match) => {
    const index = entities.length;
    entities.push(match);
    return token_for(index);
  });
  return { masked, entities };
}

function restore_entities(masked, entities) {
  const seen = new Set();
  const text = masked.replace(TOKEN_PATTERN, (match, letters) => {
    const index = letters_to_index(letters);
    if (!Number.isInteger(index) || index < 0 || index >= entities.length) return match;
    seen.add(index);
    return entities[index];
  });
  return { text, missing: entities.length - seen.size };
}

function digit_signature(text) {
  return (String(text).match(/\p{Nd}+/gu) || []).sort().join(" ");
}

function preserves_digits(original, translated) {
  return digit_signature(original) === digit_signature(translated);
}

function keep_outer_space(source, translated) {
  const lead = /^\s*/.exec(source)[0];
  const tail = /\s*$/.exec(source)[0];
  return lead + String(translated).trim() + tail;
}

function keeps_protected_content(source, translated, entities) {
  const tokens = source.match(TOKEN_PATTERN) || [];
  const found = new Set((translated.match(TOKEN_PATTERN) || []).map((token) => token.replace(/\s+/g, "").toUpperCase()));
  if (!tokens.every((token) => found.has(token.replace(/\s+/g, "").toUpperCase()))) return false;
  return preserves_digits(restore_entities(source, entities).text, restore_entities(translated, entities).text);
}

function rebuild_text(sources, translations, entities) {
  const joined = sources.map((source, index) => (
    keeps_protected_content(source, translations[index], entities) ? translations[index] : source
  )).join("");
  return restore_entities(joined, entities).text;
}

function get_sentence_segmenter(locale) {
  if (typeof Intl === "undefined" || typeof Intl.Segmenter !== "function") return null;
  try {
    return new Intl.Segmenter(locale, { granularity: "sentence" });
  } catch (e) {
    try {
      return new Intl.Segmenter(undefined, { granularity: "sentence" });
    } catch (e2) {
      return null;
    }
  }
}

function segment_sentences(text, locale) {
  if (!text.trim()) return [];
  const segmenter = get_sentence_segmenter(locale);
  if (!segmenter) return [text];
  const parts = [];
  for (const entry of segmenter.segment(text)) {
    if (entry.segment.trim()) parts.push(entry.segment);
  }
  return parts.length > 0 ? parts : [text];
}

const EXCLUDED_TAGS = new Set(["SCRIPT", "STYLE", "NOSCRIPT", "TEXTAREA", "PRE", "CODE", "KBD", "SAMP", "VAR", "TT"]);
const EXCLUDED_SELECTOR = [".aster-quoted-content", ".aster-quote-toggle", ".aster-forwarded-collapse", ".remote-content-banner", "[translate='no']", ".notranslate"].join(",");
const NON_LINGUISTIC = /^[\s\d\p{P}\p{S}]*$/u;
const node_originals = new WeakMap();

function is_excluded(node) {
  let element = node.parentElement;
  while (element) {
    if (EXCLUDED_TAGS.has(element.tagName)) return true;
    if (element.getAttribute("translate") === "no") return true;
    element = element.parentElement;
  }
  return false;
}

function is_translatable_text(value) {
  const trimmed = value.trim();
  if (trimmed.length < MIN_TRANSLATABLE_LENGTH) return false;
  return !NON_LINGUISTIC.test(trimmed);
}

function collect_translatable_nodes(root) {
  const doc = root.ownerDocument;
  if (!doc) return [];
  const excluded_roots = new Set(Array.prototype.slice.call(root.querySelectorAll(EXCLUDED_SELECTOR)));
  const walker = doc.createTreeWalker(root, NodeFilter.SHOW_TEXT);
  const nodes = [];
  for (let current = walker.nextNode(); current !== null; current = walker.nextNode()) {
    const node = current;
    if (!is_translatable_text(node.data)) continue;
    if (is_excluded(node)) continue;
    let inside_excluded = false;
    for (let element = node.parentElement; element && element !== root; element = element.parentElement) {
      if (excluded_roots.has(element)) { inside_excluded = true; break; }
    }
    if (inside_excluded) continue;
    nodes.push(node);
  }
  return nodes;
}

function apply_translations(nodes, translations) {
  if (nodes.length !== translations.length) return 0;
  let swapped = 0;
  for (let index = 0; index < nodes.length; index += 1) {
    const node = nodes[index];
    const translated = translations[index];
    if (!translated || !translated.trim()) continue;
    const original = node_originals.get(node) || node.data;
    if (translated === original) continue;
    if (!node_originals.has(node)) node_originals.set(node, node.data);
    node.textContent = translated;
    swapped += 1;
  }
  return swapped;
}

function restore_originals(root) {
  const doc = root.ownerDocument;
  if (!doc) return 0;
  const walker = doc.createTreeWalker(root, NodeFilter.SHOW_TEXT);
  let restored = 0;
  for (let current = walker.nextNode(); current !== null; current = walker.nextNode()) {
    const node = current;
    const original = node_originals.get(node);
    if (original === undefined) continue;
    if (node.data !== original) { node.textContent = original; restored += 1; }
    node_originals.delete(node);
  }
  root.removeAttribute(TRANSLATED_MARKER_ATTR);
  return restored;
}

function mark_translated(root, language) {
  root.setAttribute(TRANSLATED_MARKER_ATTR, language);
  root.setAttribute("dir", direction_for(language));
  root.setAttribute("lang", language);
}

let engine_promise = null;

async function get_translator() {
  if (!engine_promise) {
    engine_promise = (async () => {
      const mod = await import("./translator.js");
      mod.setWorkerUrlResolver(() => WORKER_URL);

      class SelfHostedBacking extends mod.TranslatorBacking {
        constructor(base) {
          super({ registryUrl: base + "/registry.json", pivotLanguage: PIVOT_LANGUAGE, cacheSize: 0 });
          this.__base = base;
        }
        async loadModelRegistery() {
          const entries = await super.loadModelRegistery();
          for (const entry of entries) {
            const files = entry.files;
            for (const part of Object.keys(files)) {
              const file = files[part];
              if (file && typeof file.name === "string") {
                const bare = file.name
                  .replace(/^https?:\/\/[^/]+/i, "")
                  .replace(/^\/+/, "");
                file.name = this.__base + "/" + bare;
              }
            }
          }
          return entries;
        }
      }

      const backing = new SelfHostedBacking(MODEL_BASE);
      const translator = new mod.BatchTranslator({ workers: 1, batchSize: 8, downloadTimeout: 0 }, backing);
      return translator;
    })();
  }
  return engine_promise;
}

const TRANSLATE_CHUNK_SIZE = 24;

async function translate_segments(translator, segments, from, to, on_progress) {
  const results = new Array(segments.length);
  let done = 0;
  let attempted = 0;
  let rejected = 0;
  let last_error = null;
  for (let start = 0; start < segments.length; start += TRANSLATE_CHUNK_SIZE) {
    const chunk = segments.slice(start, start + TRANSLATE_CHUNK_SIZE);
    const translated = await Promise.all(chunk.map((text) => {
      if (!text.trim()) return Promise.resolve(text);
      attempted += 1;
      return translator.translate({ from, to, text, html: false }).then(
        (response) => keep_outer_space(text, response.target.text),
        (error) => { rejected += 1; last_error = error; return text; },
      );
    }));
    translated.forEach((text, offset) => { results[start + offset] = text; });
    done += chunk.length;
    if (typeof on_progress === "function") on_progress(done, segments.length);
  }
  if (attempted > 0 && rejected === attempted) throw last_error;
  return results;
}

function root_element() {
  return typeof document !== "undefined" ? document.getElementById(ROOT_ID) : null;
}

async function run(from, to) {
  const normalized_from = normalize_language(from);
  const normalized_to = normalize_language(to);
  if (!normalized_from || !normalized_to || normalized_from === normalized_to) {
    post_status({ state: "error", reason: "unsupported_pair" });
    return;
  }
  const root = root_element();
  if (!root) { post_status({ state: "error", reason: "no_root" }); return; }
  post_status({ state: "translating", from: normalized_from, to: normalized_to });
  try {
    const nodes = collect_translatable_nodes(root);
    if (nodes.length === 0) { post_status({ state: "empty", from: normalized_from, to: normalized_to }); return; }

    const originals = nodes.map((node) => node_originals.get(node) || node.data);
    const protections = originals.map((text) => protect_entities(text));
    const segmented = protections.map((entry) => segment_sentences(entry.masked, normalized_from));

    const flat = [];
    const owners = [];
    segmented.forEach((segments, node_index) => {
      segments.forEach((segment) => { flat.push(segment); owners.push(node_index); });
    });

    const translator = await get_translator();
    const translated_flat = await translate_foreign_segments(translator, flat, normalized_from, normalized_to);
    if (translated_flat.length !== flat.length) { post_status({ state: "error", reason: "count_mismatch" }); return; }

    let cursor = 0;
    const per_node = segmented.map((segments, index) => {
      const translated = translated_flat.slice(cursor, cursor + segments.length);
      cursor += segments.length;
      return rebuild_text(segments, translated, protections[index].entities);
    });

    const swapped = apply_translations(nodes, per_node);
    if (swapped > 0) mark_translated(root, normalized_to);
    if (typeof window.__aster_fit === "function") { try { window.__aster_fit(); } catch (e) { /* ignore */ } }
    post_status({ state: "translated", from: normalized_from, to: normalized_to, swapped });
  } catch (error) {
    post_status({ state: "error", reason: "engine" });
  }
}

function show_original() {
  const root = root_element();
  if (!root) return;
  const restored = restore_originals(root);
  if (typeof window.__aster_fit === "function") { try { window.__aster_fit(); } catch (e) { /* ignore */ } }
  post_status({ state: "original", restored });
}

function detect(accepted_csv) {
  const root = root_element();
  if (!root) { post_detect({ detected: false, reason: "no_root" }); return; }
  const accepted = String(accepted_csv || "")
    .split(",")
    .map((code) => normalize_language(code))
    .filter(Boolean);
  const text = root.textContent || "";
  const result = detect_unaccepted_language(text, accepted);
  if (!result) {
    post_detect({ detected: false });
    return;
  }
  post_detect({ detected: true, language: result.language, confidence: result.confidence });
}

async function translate_texts(payload_json, from, to, request_id) {
  const normalized_from = normalize_language(from);
  const normalized_to = normalize_language(to);
  if (!normalized_from || !normalized_to || normalized_from === normalized_to) {
    post_status(with_id({ state: "error", reason: "unsupported_pair" }, request_id));
    return;
  }
  let originals;
  try {
    originals = JSON.parse(payload_json);
  } catch (error) {
    post_status(with_id({ state: "error", reason: "bad_payload" }, request_id));
    return;
  }
  if (!Array.isArray(originals) || originals.length === 0) {
    post_status(with_id({ state: "empty", from: normalized_from, to: normalized_to }, request_id));
    return;
  }
  post_status(with_id({ state: "translating", from: normalized_from, to: normalized_to }, request_id));
  try {
    const protections = originals.map((text) => protect_entities(String(text)));
    const segmented = protections.map((entry) => segment_sentences(entry.masked, normalized_from));
    const flat = [];
    segmented.forEach((segments) => { segments.forEach((segment) => { flat.push(segment); }); });

    const translator = await get_translator();
    const translated_flat = await translate_foreign_segments(translator, flat, normalized_from, normalized_to, (done, total) => {
      post_status(with_id({ state: "progress", done, total }, request_id));
    });
    if (translated_flat.length !== flat.length) { post_status(with_id({ state: "error", reason: "count_mismatch" }, request_id)); return; }

    let cursor = 0;
    const per_node = segmented.map((segments, index) => {
      const translated = translated_flat.slice(cursor, cursor + segments.length);
      cursor += segments.length;
      return rebuild_text(segments, translated, protections[index].entities);
    });

    post_result(with_id({ segments: per_node, from: normalized_from, to: normalized_to }, request_id));
    post_status(with_id({ state: "translated", from: normalized_from, to: normalized_to, swapped: per_node.length }, request_id));
  } catch (error) {
    post_status(with_id({ state: "error", reason: "engine" }, request_id));
  }
}

function detect_text(text, accepted_csv, request_id) {
  const accepted = String(accepted_csv || "")
    .split(",")
    .map((code) => normalize_language(code))
    .filter(Boolean);
  const result = detect_unaccepted_language(String(text || ""), accepted);
  if (!result) {
    post_detect(with_id({ detected: false }, request_id));
    return;
  }
  post_detect(with_id({ detected: true, language: result.language, confidence: result.confidence }, request_id));
}

window.__aster_translate = {
  run: run,
  show_original: show_original,
  detect: detect,
  translate_texts: translate_texts,
  detect_text: detect_text,
  model_version: MODEL_VERSION,
  supported: SUPPORTED_LANGUAGES,
};

post_status({ state: "ready" });
