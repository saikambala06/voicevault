/**
 * Turns a spoken sentence into a search: "show me videos of the wedding from last month"
 * becomes { types: [Videos], date: Last month, words: [wedding] }.
 */

const EDGE_BEFORE = '(?<![\\p{L}\\p{M}\\p{N}])';
const EDGE_AFTER = '(?![\\p{L}\\p{M}\\p{N}])';
const phrase = (source) => new RegExp(`${EDGE_BEFORE}(?:${source})${EDGE_AFTER}`, 'u');

const MONTHS = ['january', 'february', 'march', 'april', 'may', 'june', 'july', 'august', 'september', 'october', 'november', 'december'];
const MONTH = 'jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?';
const YEAR = '(?:19|20)\\d\\d';
const NUMBERS = { a: 1, an: 1, one: 1, two: 2, three: 3, four: 4, five: 5, six: 6, seven: 7, eight: 8, nine: 9, ten: 10, twelve: 12, thirty: 30, couple: 2, few: 3 };
const COUNT = `\\d{1,3}|${Object.keys(NUMBERS).join('|')}`;
const toNumber = (word) => NUMBERS[word] ?? Number(word);
const toMonth = (word) => MONTHS.findIndex((month) => month.startsWith(word.slice(0, 3)));
const title = (word) => word[0].toUpperCase() + word.slice(1);

/** Calendar maths in the phone's time zone. Weeks start on Monday. */
function calendar(now, tzMinutes) {
  const shift = tzMinutes * 60_000;
  const local = new Date(now.getTime() + shift);
  const y = local.getUTCFullYear();
  const m = local.getUTCMonth();
  const d = local.getUTCDate();
  const at = (year, month, day) => new Date(Date.UTC(year, month, day) - shift);
  const monday = d - ((local.getUTCDay() + 6) % 7);
  return {
    y, m, d,
    days: (first, count, label) => ({ from: at(y, m, d + first), to: at(y, m, d + first + count), label }),
    week: (offset, label) => ({ from: at(y, m, monday + offset * 7), to: at(y, m, monday + offset * 7 + 7), label }),
    month: (year, month, label) => ({ from: at(year, month, 1), to: at(year, month + 1, 1), label }),
    year: (year, label) => ({ from: at(year, 0, 1), to: at(year + 1, 0, 1), label }),
    day: (year, month, day, label) => ({ from: at(year, month, day), to: at(year, month, day + 1), label }),
  };
}

function onDate(cal, day, monthWord, yearWord) {
  const month = toMonth(monthWord);
  if (day < 1 || day > 31) return null;
  let year = Number(yearWord) || cal.y;
  if (!yearWord && (month > cal.m || (month === cal.m && day > cal.d))) year -= 1; // "5 December" said in March is last year's.
  return cal.day(year, month, day, `${day} ${title(MONTHS[month])} ${year}`);
}

const DATE_RULES = [
  [phrase(`(${MONTH}) (?:of )?last year|last year (${MONTH})`), (cal, [, before, after]) => {
    const month = toMonth(before ?? after);
    return cal.month(cal.y - 1, month, `${title(MONTHS[month])} ${cal.y - 1}`);
  }],
  [phrase('day before yesterday|మొన్న|परसों'), (cal) => cal.days(-2, 1, 'Day before yesterday')],
  [phrase('yesterdays?|నిన్న|నిన్నటి|कल'), (cal) => cal.days(-1, 1, 'Yesterday')],
  [phrase('todays?|tonight|this morning|ఈ ?రోజు|ఈరోజుటి|నేటి|నేడు|आज'), (cal) => cal.days(0, 1, 'Today')],
  [phrase(`(?:last|past|previous) (${COUNT})(?: of)? (day|week|month|year)s?`), (cal, [, count, unit]) => {
    const n = toNumber(count);
    const range = { day: cal.days(-n, n + 1), week: cal.days(-n * 7, n * 7 + 1) }[unit]
      ?? { from: cal.month(unit === 'year' ? cal.y - n : cal.y, unit === 'month' ? cal.m - n : cal.m).from, to: cal.days(0, 1).to };
    return { ...range, label: `Last ${n} ${unit}${n === 1 ? '' : 's'}` };
  }],
  [phrase(`(${COUNT}) (day|week|month|year)s? (?:ago|back)`), (cal, [, count, unit]) => {
    const n = toNumber(count);
    const label = `${n} ${unit}${n === 1 ? '' : 's'} ago`;
    if (unit === 'day') return cal.days(-n, 1, label);
    if (unit === 'week') return cal.week(-n, label);
    if (unit === 'month') return cal.month(cal.y, cal.m - n, label);
    return cal.year(cal.y - n, label);
  }],
  [phrase('this weeks?|ఈ వారం|इस (?:हफ्ते|हफ़्ते|सप्ताह)'), (cal) => cal.week(0, 'This week')],
  [phrase('(?:last|past|previous) weeks?|(?:గత|పోయిన) వారం|पिछले (?:हफ्ते|हफ़्ते|सप्ताह)'), (cal) => cal.week(-1, 'Last week')],
  [phrase('this months?|ఈ నెల|इस (?:महीने|माह)'), (cal) => cal.month(cal.y, cal.m, 'This month')],
  [phrase('(?:last|past|previous) months?|(?:గత|పోయిన) నెల|पिछले (?:महीने|माह)'), (cal) => cal.month(cal.y, cal.m - 1, 'Last month')],
  [phrase('this years?|ఈ (?:సంవత్సరం|ఏడాది)|इस (?:साल|वर्ष)'), (cal) => cal.year(cal.y, 'This year')],
  [phrase('(?:last|past|previous) years?|(?:గత|పోయిన) (?:సంవత్సరం|ఏడాది)|पिछले (?:साल|वर्ष)'), (cal) => cal.year(cal.y - 1, 'Last year')],
  [phrase(`(\\d{1,2})(?:st|nd|rd|th)? (?:of )?(${MONTH})(?: (${YEAR}))?`), (cal, [, day, month, year]) => onDate(cal, Number(day), month, year)],
  [phrase(`(${MONTH}) (\\d{1,2})(?:st|nd|rd|th)?(?: (${YEAR}))?`), (cal, [, month, day, year]) => onDate(cal, Number(day), month, year)],
  [phrase(`(?:(?:in|from|of|during|last|this) )?(${MONTH})(?: (${YEAR}))?`), (cal, match) => {
    const [whole, word, yearWord] = match;
    // A bare "jan" or "mar" is more likely part of a name, and "may I" is not a month.
    if (whole.length === 3 && whole !== 'may') return null;
    if (whole === 'may' && /(?:^| )(?:i|we|you|it) may(?: |$)|(?:^| )may (?:i|we|you|be|have)(?: |$)/.test(match.input)) return null;
    const month = toMonth(word);
    const year = Number(yearWord) || (month > cal.m ? cal.y - 1 : cal.y);
    return cal.month(year, month, `${title(MONTHS[month])} ${year}`);
  }],
  [phrase(`(?:(?:in|from|of|during|year) )?(${YEAR})`), (cal, [, year]) => (Number(year) <= cal.y ? cal.year(Number(year), year) : null)],
];

const byExtension = (label, list) => ({ label, extensions: list.split(' ') });
const TYPE_RULES = [
  [phrase('pdfs?(?: (?:files?|documents?))?|పీడీఎఫ్|पीडीएफ'), byExtension('PDFs', 'pdf')],
  [phrase('(?:excel|spread ?sheets?)(?: (?:sheets?|files?|documents?))?|ఎక్సెల్|एक्सेल'), byExtension('Spreadsheets', 'xls xlsx ods csv tsv numbers')],
  [phrase('(?:power ?points?|ppts?|presentations?|slides?)(?: (?:files?|slides?|presentations?))?'), byExtension('Presentations', 'ppt pptx odp key')],
  [phrase('word (?:documents?|files?|docs?)'), byExtension('Word documents', 'doc docx odt rtf')],
  [phrase('text files?'), byExtension('Text files', 'txt md log')],
  [phrase('(?:zips?|archives?)(?: (?:files?|folders?))?'), byExtension('Archives', 'zip rar 7z tar gz')],
  [phrase('apks?(?: files?)?'), byExtension('Apps', 'apk aab xapk')],
  [phrase('gifs?'), byExtension('GIFs', 'gif')],
  [phrase('photos?|photographs?|pictures?|pics?|images?|(?:ఫోటో|ఫొటో|చిత్ర)[\\p{L}\\p{M}]*|(?:फोटो|फ़ोटो|तस्वीर)[\\p{L}\\p{M}]*'), { label: 'Photos', kind: 'image' }],
  [phrase('videos?|movies?|clips?|వీడియో[\\p{L}\\p{M}]*|(?:वीडियो|विडियो)[\\p{L}\\p{M}]*'), { label: 'Videos', kind: 'video' }],
  [phrase('audios?|songs?|music|voice (?:notes?|messages?)|(?:ఆడియో|పాట)[\\p{L}\\p{M}]*|ऑडियो|गान[ाे]|गीत'), { label: 'Audio', kind: 'audio' }],
  [phrase('documents?|docs?|(?:డాక్యుమెంట్|పత్రా)[\\p{L}\\p{M}]*|दस्तावेज़?|डॉक्यूमेंट'), { label: 'Documents', kind: 'document' }],
];

// Words people say around a search without meaning them as part of the name.
const FILLER = new Set(`
  show me find search searching look looking for get open give display bring fetch play view see check please
  can could you i we want wanna need to do did would like the a an all any every my our mine of in into from with
  inside under on at by and that this which is are was were have has had named called titled name
  file files folder folders saved save stored store uploaded upload added taken took clicked captured
  recorded shot where put kept keep some latest recent newest new hey ok okay vault voicevault assistant app
  చూపించు చూపించండి చూపు వెతుకు వెతకండి వెతికి కావాలి ఓపెన్ చెయ్యి చేయి చేయండి నా నాకు మా లో లోని నుండి నుంచి ఉన్న
  ఫైల్ ఫైల్స్ ఫైళ్లు ఫోల్డర్ అన్ని అన్నీ తీసిన సేవ్ చేసిన
  दिखाओ दिखाइए दिखाएं दिखाएँ दिखा खोजो खोजें खोजिए ढूंढो ढूँढो ढूंढें खोलो खोलें चाहिए मेरे मेरी मेरा मुझे हमारे में से की के का को
  वाले वाली वाला सभी सब सारे सारी फाइल फ़ाइल फाइलें फ़ाइलें फोल्डर फ़ोल्डर और
`.trim().split(/\s+/));

const FOLDER_WORD = /(?:^| )(?:folders?|ఫోల్డర్|फोल्डर|फ़ोल्डर)(?: |$)/u;

export function understand(spoken, { now = new Date(), tzMinutes = 0 } = {}) {
  const heard = spoken.normalize('NFC').toLowerCase().replace(/['’]/g, '').replace(/[^\p{L}\p{M}\p{N}]+/gu, ' ').trim();
  const cal = calendar(now, tzMinutes);
  let rest = heard;

  /** Runs the first rule that matches and cuts its words out of the sentence. */
  const take = (rules, build) => {
    for (const [pattern, value] of rules) {
      const match = rest.match(pattern);
      const result = match && build(value, match);
      if (!result) continue;
      rest = `${rest.slice(0, match.index)} ${rest.slice(match.index + match[0].length)}`.replace(/\s+/g, ' ').trim();
      return { ...result, words: match[0].split(' ').filter((word) => !FILLER.has(word)) };
    }
    return null;
  };

  const date = take(DATE_RULES, (build, match) => build(cal, match));
  const types = []; // "photos and videos" asks for both.
  for (let type = take(TYPE_RULES, (value) => value); type; type = take(TYPE_RULES, (value) => value)) types.push(type);
  const all = rest.split(' ').filter(Boolean);
  let words = all.filter((word) => !FILLER.has(word));

  // If every word looked like filler, the filler may be the name: "open me.txt", "new".
  const askedForEverything = /(?:^| )(?:all|files?|everything)(?: |$)|అన్ని|सभी|सब/u.test(heard);
  if (words.length === 0 && !date && types.length === 0 && !askedForEverything) words = all;

  return {
    heard,
    date,
    types,
    words,
    wantsFolder: FOLDER_WORD.test(heard),
    folderWords: heard.split(' ').filter((word) => word && !FILLER.has(word)),
  };
}
