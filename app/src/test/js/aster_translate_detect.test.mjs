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

import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import vm from "node:vm";

const script_path = fileURLToPath(
  new URL("../../full/assets/bergamot/aster_translate.js", import.meta.url),
);

function load_detector() {
  const detections = [];
  const window = {
    AsterTranslateBridge: {
      on_detect: (json) => detections.push(JSON.parse(json)),
      on_status: () => {},
      on_result: () => {},
    },
  };
  vm.runInNewContext(readFileSync(script_path, "utf8"), { window, console });

  return (text, accepted = "en") => {
    window.__aster_translate.detect_text(text, accepted);

    return detections.pop();
  };
}

const detect = load_detector();

const PORTUGUESE_FIRST_MESSAGE =
  "Olá, bom dia. Não consigo aceder à minha conta desde ontem e gostaria de saber o que posso fazer para resolver este problema. Obrigada pela vossa ajuda.";

const PORTUGUESE_SECOND_MESSAGE =
  "Boa tarde. O único email onde me perseguem, neste momento é o institucional, ... Agradeço desde já o vosso esforço. Teresa Silva Teresa";

test("detects both portuguese messages of one thread", () => {
  assert.equal(detect(PORTUGUESE_FIRST_MESSAGE).language, "pt");
  assert.equal(detect(PORTUGUESE_SECOND_MESSAGE).language, "pt");
});

test("detects a short courtesy reply", () => {
  assert.equal(
    detect("Boa tarde. Agradeço desde já o vosso esforço. Teresa Silva").language,
    "pt",
  );
});

test("does not treat words shared by spanish and portuguese as spanish", () => {
  assert.equal(
    detect(
      "Boa tarde, escrevo desde casa porque o sistema não abre neste momento e já tentei várias vezes.",
    ).language,
    "pt",
  );
});

test("detects portuguese written mostly with nasal vowel endings", () => {
  assert.equal(
    detect(
      "As condições da promoção e a duração da campanha mudaram, e as instruções novas seguem em anexo para revisão.",
    ).language,
    "pt",
  );
});

test("detects spanish written mostly with words that use the letter ñ", () => {
  assert.equal(
    detect(
      "Mañana el señor Muñoz enviará el año fiscal al equipo de diseño, sin ningún cambio importante.",
    ).language,
    "es",
  );
});

test("still detects other languages", () => {
  assert.equal(
    detect(
      "Hola, hemos recibido su pedido y le agradecemos su confianza. Puede consultar la factura adjunta para mas detalles.",
    ).language,
    "es",
  );
  assert.equal(
    detect(
      "Guten Tag, wir haben Ihre Bestellung erhalten und werden sie in den nächsten Tagen versenden. Bitte beachten Sie die beigefügte Rechnung.",
    ).language,
    "de",
  );
});

test("leaves an english message signed with a portuguese name alone", () => {
  assert.equal(
    detect(
      "Hi there, thanks for the quick reply. The invoice is attached and I will call you tomorrow.\n\nBest regards,\nJoão Simões",
    ).detected,
    false,
  );
});

const ENGLISH_PARAGRAPH =
  "Hello everyone, the summer schedule for the community garden is ready and you can find it below. We have moved the watering hours to the evening because it is cooler, and we would like you to tell us if this works for you.";

const GERMAN_PARAGRAPH =
  "Hallo zusammen, der Sommerplan für den Gemeinschaftsgarten ist fertig und Sie finden ihn unten. Wir haben die Zeiten zum Gießen auf den Abend verlegt, weil es dann kühler ist, und wir bitten Sie um eine kurze Antwort.";

const FRENCH_PARAGRAPH =
  "Bonjour à tous, le programme du jardin est prêt et vous pouvez le consulter dans le document joint. Nous avons déplacé les heures pour le soir, merci de nous dire si cette solution est bonne pour vous.";

const JAPANESE_PARAGRAPH =
  "こんにちは。夏の予定表ができましたのでお知らせします。水やりの時間は夕方に変更しました。ご都合が悪い場合はご連絡ください。";

test("leaves mail written only in an accepted language alone", () => {
  const accepted_mail = {
    en: ENGLISH_PARAGRAPH,
    de: GERMAN_PARAGRAPH,
    fr: FRENCH_PARAGRAPH,
    pt: `${PORTUGUESE_FIRST_MESSAGE}\n\n${PORTUGUESE_SECOND_MESSAGE}`,
    ja: `${JAPANESE_PARAGRAPH}\n\n東京都千代田区丸の内一丁目九番一号`,
  };

  for (const [language, text] of Object.entries(accepted_mail)) {
    assert.equal(detect(text, language).detected, false, language);
    assert.equal(detect(`${text}\n\n${text}`, language).detected, false, language);
  }
});

test("detects mail written only in another language", () => {
  assert.equal(detect(GERMAN_PARAGRAPH).language, "de");
  assert.equal(detect(FRENCH_PARAGRAPH).language, "fr");
  assert.equal(detect(JAPANESE_PARAGRAPH).language, "ja");
});

test("detects the other language in a half and half mail in either order", () => {
  for (const [language, paragraph] of [
    ["de", GERMAN_PARAGRAPH],
    ["fr", FRENCH_PARAGRAPH],
    ["ja", JAPANESE_PARAGRAPH],
  ]) {
    assert.equal(
      detect(`${ENGLISH_PARAGRAPH}\n\n${paragraph}`).language,
      language,
    );
    assert.equal(
      detect(`${paragraph}\n\n${ENGLISH_PARAGRAPH}`).language,
      language,
    );
  }
});

test("detects a half and half mail that has no line breaks", () => {
  assert.equal(detect(`${ENGLISH_PARAGRAPH} ${GERMAN_PARAGRAPH}`).language, "de");
});

test("detects a foreign paragraph in a mostly english mail", () => {
  assert.equal(
    detect(
      `${ENGLISH_PARAGRAPH}\n\n${ENGLISH_PARAGRAPH}\n\n${GERMAN_PARAGRAPH}\n\n${ENGLISH_PARAGRAPH}`,
    ).language,
    "de",
  );
});

test("detects a long foreign section in a very long english mail", () => {
  const english = Array.from({ length: 12 }, () => ENGLISH_PARAGRAPH).join("\n\n");

  assert.equal(
    detect(`${english}\n\n${GERMAN_PARAGRAPH}\n\n${GERMAN_PARAGRAPH}\n\n${GERMAN_PARAGRAPH}`).language,
    "de",
  );
});

test("detects the unread language when every other part is accepted", () => {
  assert.equal(
    detect(`${ENGLISH_PARAGRAPH}\n\n${GERMAN_PARAGRAPH}\n\n${FRENCH_PARAGRAPH}`, "en,de").language,
    "fr",
  );
  assert.equal(
    detect(`${ENGLISH_PARAGRAPH}\n\n${GERMAN_PARAGRAPH}`, "en,de").detected,
    false,
  );
});

test("leaves an english mail with a short foreign quote alone", () => {
  assert.equal(
    detect(
      `${ENGLISH_PARAGRAPH}\n\nAs my neighbor says, "Der frühe Vogel fängt den Wurm, und das ist auch gut."\n\n${ENGLISH_PARAGRAPH}`,
    ).detected,
    false,
  );
  assert.equal(
    detect(`${ENGLISH_PARAGRAPH}\n\nThe sign said 本日は休業です.\n\n${ENGLISH_PARAGRAPH}`).detected,
    false,
  );
});

test("does not guess on a very short latin mail", () => {
  assert.equal(detect("Danke, bis morgen.").detected, false);
  assert.equal(detect("Thanks, see you.").detected, false);
});

test("detects a short mail written in another script", () => {
  assert.equal(detect("明日の会議は十時からです。").language, "ja");
  assert.equal(detect("ok 好的").detected, false);
});

test("does not guess on mail with little text", () => {
  assert.equal(detect("").detected, false);
  assert.equal(
    detect("https://example.com/a\n\nOrder 48213\n\n12:30\n\n+49 30 1234567\n\nBerlin, Hamburg, München").detected,
    false,
  );
});

test("ignores foreign text inside quoted lines and signatures", () => {
  assert.equal(
    detect(`${ENGLISH_PARAGRAPH}\n\n> ${GERMAN_PARAGRAPH}\n-- \n${GERMAN_PARAGRAPH}`).detected,
    false,
  );
});

test("does not take informal dutch or german for french", () => {
  assert.equal(
    detect(
      "Hiermee ontgrendel je de map en verwijder je de extra beveiligingslaag. Je gegevens blijven versleuteld.",
      "nl",
    ).detected,
    false,
  );
  assert.equal(
    detect(
      "Dein Konto hat keinen Rettungscode. Ohne ihn kommst du nicht mehr hinein, wenn du alle Geräte verlierst.",
      "de",
    ).detected,
    false,
  );
});
