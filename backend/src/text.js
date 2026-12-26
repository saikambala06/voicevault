/**
 * Text matching for voice search. Speech recognisers rarely spell names the way people type them
 * ("aadhaar" / "adhar", "Lakshmi" / "Laxmi"), and may answer in Telugu or Hindi script while the
 * file name is in English. These helpers compare how words sound as well as how they are spelled.
 */

/** Splits file names the way people say them: "IMG_2034-goaTrip" gives img, 2034, goa, trip. */
export function tokenize(text) {
  return text
    .normalize('NFC')
    .replace(/['’]/g, '')
    .replace(/([\p{Ll}\p{N}])(\p{Lu})/gu, '$1 $2')
    .replace(/(\p{L})(\p{N})/gu, '$1 $2')
    .replace(/(\p{N})(\p{L})/gu, '$1 $2')
    .toLowerCase()
    .match(/[\p{L}\p{M}\p{N}]+/gu) ?? [];
}

// Unicode lays out every Indic script in the same order, so one table reads them all.
const INDIC_BLOCKS = [0x0900, 0x0980, 0x0a00, 0x0a80, 0x0b00, 0x0b80, 0x0c00, 0x0c80, 0x0d00];
const FIRST_CONSONANT = 0x15;
const CONSONANTS = 'k kh g gh n ch chh j jh n t th d dh n t th d dh n n p ph b bh m y r r l l l v sh sh s h'.split(' ');
const VOWELS = {
  0x05: 'a', 0x06: 'aa', 0x07: 'i', 0x08: 'ii', 0x09: 'u', 0x0a: 'uu', 0x0b: 'ri', 0x0d: 'e', 0x0e: 'e',
  0x0f: 'e', 0x10: 'ai', 0x11: 'o', 0x12: 'o', 0x13: 'o', 0x14: 'au',
};
const VOWEL_SIGNS = {
  0x3e: 'aa', 0x3f: 'i', 0x40: 'ii', 0x41: 'u', 0x42: 'uu', 0x43: 'ri', 0x45: 'e', 0x46: 'e',
  0x47: 'e', 0x48: 'ai', 0x49: 'o', 0x4a: 'o', 0x4b: 'o', 0x4c: 'au',
};
const NUKTA = 0x3c;
const VIRAMA = 0x4d;

/** "రవి పెళ్లి" becomes "ravi pelli". Text in other scripts passes through unchanged. */
export function toLatin(text) {
  let out = '';
  let openConsonant = false; // A consonant carries an "a" unless a vowel sign or virama follows.
  let block;
  const close = () => { if (openConsonant) out += 'a'; openConsonant = false; };

  for (const char of text) {
    const code = char.codePointAt(0);
    const home = INDIC_BLOCKS.find((start) => code >= start && code < start + 0x80);
    if (home === undefined) { finishWord(); out += char; continue; }
    block = home;
    const at = code - home;
    const consonant = CONSONANTS[at - FIRST_CONSONANT];
    if (consonant) { close(); out += consonant; openConsonant = true; }
    else if (VOWEL_SIGNS[at]) { out += VOWEL_SIGNS[at]; openConsonant = false; }
    else if (at === VIRAMA) openConsonant = false;
    else if (at !== NUKTA) {
      close();
      if (VOWELS[at]) out += VOWELS[at];
      else if (at === 0x01 || at === 0x02) out += 'n';
      else if (at === 0x03) out += 'h';
      else if (at >= 0x66 && at <= 0x6f) out += String(at - 0x66);
    }
  }
  finishWord();
  return out;

  function finishWord() {
    if (openConsonant && block < 0x0b00) openConsonant = false; // Hindi and its neighbours drop the last "a".
    close();
  }
}

/** A rough spelling of how a word sounds, tuned for Indian names written in English letters. */
export function soundKey(word) {
  return toLatin(word)
    .normalize('NFKD')
    .replace(/[^a-z0-9]/g, '')
    .replace(/x/g, 'ks')
    .replace(/ph/g, 'f')
    .replace(/c(?=[eiy])/g, 's')
    .replace(/ck|c(?!h)|q/g, 'k')
    .replace(/([bcdgjkst])h/g, '$1')
    .replace(/w/g, 'v')
    .replace(/z/g, 'j')
    .replace(/ee|ii/g, 'i')
    .replace(/oo|uu|ou/g, 'u')
    .replace(/a[iy]|e[iy]/g, 'e')
    .replace(/(ie|y)$/, 'i')
    .replace(/(.)\1+/g, '$1')
    .replace(/(.)h$/, '$1');
}

/** Edit distance, giving up as soon as it passes `limit`. */
export function editDistance(a, b, limit) {
  if (Math.abs(a.length - b.length) > limit) return limit + 1;
  let previous = Array.from({ length: b.length + 1 }, (_, i) => i);
  for (let i = 1; i <= a.length; i++) {
    const row = [i];
    let best = i;
    for (let j = 1; j <= b.length; j++) {
      row[j] = Math.min(previous[j] + 1, row[j - 1] + 1, previous[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1));
      best = Math.min(best, row[j]);
    }
    if (best > limit) return limit + 1;
    previous = row;
  }
  return previous[b.length];
}

const singular = (word) => (word.length > 3 ? word.replace(/ies$/, 'y').replace(/([^s])s$/, '$1') : word);

/** How well a spoken word fits a word from a file, from 0 (no) to 1 (exact). */
export function wordScore(spoken, written) {
  if (spoken === written) return 1;
  if (spoken.length >= 2 && written.startsWith(spoken)) return 0.9;
  if (singular(spoken) === singular(written)) return 0.9;
  if (/^\d+$/.test(spoken) || /^\d+$/.test(written)) return spoken.length >= 3 && written.includes(spoken) ? 0.75 : 0;
  if (spoken.length >= 4 && written.includes(spoken)) return 0.75;

  const a = soundKey(spoken);
  const b = soundKey(written);
  if (a.length < 3 || b.length < 3) return 0;
  if (a === b) return 0.8;
  if (a.length >= 4 && b.startsWith(a)) return 0.7;
  const longest = Math.max(a.length, b.length);
  if (longest >= 5 && editDistance(a, b, 1) <= 1) return 0.6;
  if (longest >= 8 && editDistance(a, b, 2) <= 2) return 0.5;
  return 0;
}
