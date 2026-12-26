/**
 * Deep search: groups of words that mean the same thing to a person looking through
 * their own files. Every word in a group can match every other word, so asking for
 * "god photos" also finds krishna.jpg, a Tirupati trip album, a Diwali pooja picture
 * or a note that says "temple visit" — even though none of them contains the word
 * "god". Hindi and Telugu spellings are included; the fuzzy matcher in text.js
 * compares them across scripts.
 *
 * Matching through a group always scores below a direct name match, so files that
 * really are called "god" still come first.
 */
import { toLatin, soundKey } from './text.js';

const GROUPS = [
  {
    name: 'god',
    words: [
      'god', 'gods', 'deity', 'deities', 'divine', 'holy', 'sacred', 'worship',
      'deva', 'devi', 'devudu', 'devulu', 'devatha', 'daivam', 'swamy', 'swami', 'prabhu',
      'bhagwan', 'bhagawan', 'bhagavan', 'bhagavanta', 'ishwar', 'iswar', 'murti', 'murthy',
      'idol', 'vigraham', 'krishna', 'krsna', 'govinda', 'gopal', 'gopala', 'radha',
      'rama', 'ram', 'sita', 'hanuman', 'anjaneya', 'ganesha', 'ganesh', 'ganapati',
      'vinayaka', 'bappa', 'shiva', 'sankara', 'shankar', 'shankara', 'mahadev', 'rudra',
      'vishnu', 'narayana', 'lakshmi', 'laxmi', 'saraswati', 'durga', 'kali', 'parvati',
      'saibaba', 'shirdi', 'baba', 'venkateswara', 'srinivasa', 'balaji', 'tirupati',
      'tirumala', 'murugan', 'subramanya', 'kartikeya', 'surya', 'ayyappa', 'sabarimala',
      'nandi', 'garuda', 'jesus', 'jesu', 'christ', 'mary', 'cross', 'church', 'cathedral',
      'christian', 'bible', 'allah', 'mosque', 'masjid', 'quran', 'namaz', 'gurudwara',
      'buddha', 'mahavir', 'jain', 'temple', 'mandir', 'mandiram', 'devasthanam',
      'kshetram', 'koil', 'kovil', 'gudi', 'shrine', 'gopuram', 'sanctum',
      'puja', 'pooja', 'archana', 'harathi', 'arathi', 'aarti', 'arti', 'deepam', 'diya',
      'abhishekam', 'homam', 'hawan', 'yagna', 'yaga', 'vratham', 'vrat', 'prasad',
      'prasadam', 'naivedyam', 'bhakti', 'bhakthi', 'darshan', 'darshanam', 'seva',
      'bhajan', 'keerthana', 'kirtan', 'mantra', 'stotram', 'ramayana', 'sundarakanda',
      'bhagavadgita', 'gita', 'pilgrimage', 'ramzan', 'eid', 'hindu',
      'भगवान', 'भगवान्', 'देवता', 'देवी', 'ईश्वर', 'मूर्ति', 'पूजा', 'मंदिर', 'मंदिर',
      'आरती', 'प्रसाद', 'दर्शन', 'भजन', 'मंत्र', 'कृष्ण', 'राम', 'हनुमान', 'गणेश', 'शिव',
      'विष्णु', 'लक्ष्मी', 'यज्ञ', 'तीर्थ', 'धर्म', 'मस्जिद', 'गिरजा', 'ईद',
      'దేవుడు', 'దేవులు', 'దేవరు', 'దేవత', 'దేవతలు', 'భగవంతుడు', 'స్వామి', 'స్వామి వారు',
      'పూజ', 'పూజలు', 'గుడి', 'గుళ్ళు', 'క్షేత్రం', 'దేవస్థానం', 'మూర్తి', 'విగ్రహం',
      'ప్రసాదం', 'దర్శనం', 'హరతి', 'భజన', 'కృష్ణుడు', 'రాముడు', 'వినాయకుడు', 'శివుడు',
      'వెంకటేశ్వరుడు', 'వేణుగోపాల్', 'దేవుని',
    ],
  },
  {
    name: 'family',
    words: [
      'family', 'families', 'relatives', 'parents', 'mother', 'mom', 'mummy', 'mommy',
      'father', 'dad', 'daddy', 'papa', 'brother', 'sister', 'son', 'daughter', 'kids',
      'children', 'child', 'baby', 'wife', 'husband', 'grandparents', 'grandmother',
      'grandfather', 'grandma', 'grandpa', 'aunt', 'uncle', 'cousin', 'cousins',
      'amma', 'ammamma', 'nanna', 'thatha', 'pinni', 'babai', 'annayya', 'anna', 'akka',
      'chelli', 'thammudu', 'vadina', 'bava', 'maradalu', 'nani', 'nana', 'ammai',
      'maa', 'mata', 'pitaji', 'bhai', 'behen', 'didi', 'bhabhi', 'dadi', 'beta', 'beti',
      'parivaar', 'parivar', 'गरिवार', 'परिवार', 'माँ', 'मां', 'पापा', 'भाई', 'बहन', 'दादी', 'नानी',
      'కుటుంబం', 'అమ్మ', 'నాన్న', 'అమ్మమ్మ', 'తాతయ్య', 'అన్నయ్య', 'అక్క', 'చెల్లి', 'తమ్ముడు', 'పిన్ని', 'బావయ్య', 'బావ',
    ],
  },
  {
    name: 'wedding',
    words: [
      'wedding', 'weddings', 'marriage', 'married', 'engagement', 'bride', 'groom',
      'dulhan', 'dulha', 'sangeet', 'haldi', 'mehendi', 'mandap', 'vivah', 'vivaham',
      'shadi', 'shaadi', 'byah', 'honeymoon', 'matrimony', 'mangala', 'mangalsnanam',
      'pellikkuthura', 'pellikoduku', 'kashi', 'jeelakarra',
      'शादी', 'विवाह', 'ब्याह', 'दुल्हन', 'दूल्हा', 'मेहंदी', 'सगाई',
      'పెళ్లి', 'పెళ్లిళ్ళు', 'పెండ్లి', 'వివాహం', 'పెళ్లికూతురు', 'పెళ్లికొడుకు',
    ],
  },
  {
    name: 'festival',
    words: [
      'festival', 'festivals', 'celebration', 'mela', 'diwali', 'deepavali', 'dipavali',
      'holi', 'rakhi', 'dasara', 'dassera', 'dussehra', 'navratri', 'batukamma',
      'bathukamma', 'bonalu', 'sankranti', 'pongal', 'ugadi', 'ramnavami', 'chaturthi',
      'chavithi', 'varalakshmi', 'krishnashtami', 'janmashtami', 'shivaratri', 'nagula',
      'atla', 'karva', 'christmas', 'xmas', 'onam', 'vishu', 'baisakhi', 'lohri',
      'padwa', 'gurupurab', 'kite', 'fireworks', 'crackers',
      'दिवाली', 'दीपावली', 'होली', 'राखी', 'त्योहार', 'त्यौहार', 'उत्सव', 'ईद', 'बकरा',
      'పండుగ', 'పండుగలు', 'దీపావళి', 'సంక్రాంతి', 'ఉగాది', 'వినాయక', 'బతుకమ్మ', 'దసరా', 'క్రిస్మస్',
    ],
  },
  {
    name: 'birthday',
    words: ['birthday', 'bday', 'cake', 'candles', 'janmadina', 'जन्मदिन', 'जन्मदिवस', 'పుట్టినరోజు', 'పుట్టిన రోజు'],
  },
  {
    name: 'trip',
    words: [
      'trip', 'tour', 'travel', 'travelling', 'travelled', 'traveling', 'vacation',
      'holiday', 'holidays', 'outing', 'picnic', 'excursion', 'sightseeing', 'tourist',
      'tourism', 'journey', 'roadtrip', 'yatra', 'యాత్ర', 'విహారం', 'ట్రిప్', 'यात्रा', 'सफर', 'सफ़र', 'घूमना', 'सैर',
    ],
  },
  {
    name: 'food',
    words: [
      'food', 'dish', 'dishes', 'meals', 'lunch', 'dinner', 'breakfast', 'brunch',
      'tiffin', 'snacks', 'biryani', 'biriyani', 'pulao', 'curry', 'sambar', 'dosa',
      'idli', 'vada', 'upma', 'pulihora', 'sweet', 'sweets', 'mithai', 'dessert',
      'restaurant', 'cafe', 'dhaba', 'cooking', 'recipe', 'kitchen',
      'भोजन', 'खाना', 'डिनर', 'मिठाई', 'रसोई', 'भोजनालय', 'భోజనం', 'వంటకాలు', 'తిండి', 'కూర', 'పండి', 'వంట',
    ],
  },
  {
    name: 'nature',
    words: [
      'nature', 'sunset', 'sunrise', 'beach', 'beaches', 'sea', 'ocean', 'mountain',
      'mountains', 'hills', 'hillstation', 'river', 'waterfall', 'waterfalls', 'lake',
      'garden', 'flowers', 'flower', 'park', 'trees', 'forest', 'sky', 'clouds', 'moon',
      'stars', 'rainbow', 'rain', 'rainy', 'monsoon', 'snow',
      'समुद्र', 'नदी', 'पहाड़', 'फूल', 'झरना', 'बारिश', 'बरसात', 'सूर्योदय', 'सूर्यास्त',
      'సముద్రం', 'నది', 'కొండ', 'పూలు', 'వర్షం', 'వర్షాలు', 'ఆకాశం', 'చంద్రుడు', 'నక్షత్రాలు',
    ],
  },
  {
    name: 'papers',
    words: [
      'aadhaar', 'aadhar', 'adhar', 'adhaar', 'passport', 'visa', 'licence', 'license',
      'voter', 'ration', 'certificate', 'certificates', 'marksheet', 'marksheetmemo',
      'memo', 'result', 'bonafide', 'insurance', 'policy', 'bill', 'bills', 'invoice',
      'invoices', 'receipt', 'receipts', 'statement', 'loan', 'tax',
      'आधार', 'पासपोर्ट', 'पर्ची', 'बिल', 'रसीद', 'ఆధార్', 'పాస్‌పోర్ట్', 'బిల్లు', 'రశీదు', 'సర్టిఫికేట్', 'మార్కులు',
    ].filter(Boolean),
  },
  {
    name: 'house',
    words: [
      'house', 'home', 'construction', 'building', 'flat', 'apartment', 'villa',
      'housewarming', 'vastu', 'renovation', 'gruhapravesam', 'grihapravesam', 'griha',
      'घर', 'मकान', 'गृहप्रवेश', 'इमारत', 'ఇల్లు', 'ఇంటి', 'గృహప్రవేశం', 'కట్టడం', 'భవనం',
    ],
  },
  {
    name: 'study',
    words: [
      'school', 'college', 'university', 'class', 'classes', 'classroom', 'study',
      'studies', 'exam', 'exams', 'test', 'marks', 'grades', 'project', 'assignment',
      'homework', 'semester', 'tuition', 'coaching', 'notes', 'textbook', 'पाठशाला',
      'विद्यालय', 'स्कूल', 'कॉलेज', 'परीक्षा', 'पढ़ाई', 'పాఠశాల', 'కాలేజీ', 'పరీక్ష', 'చదువు', 'గ్రేడులు',
    ],
  },
  {
    name: 'work',
    words: [
      'office', 'job', 'salary', 'payslip', 'appraisal', 'resume', 'interview',
      'meeting', 'client', 'workshop', 'ऑफिस', 'नौकरी', 'तनख्वाह', 'काम', 'कार्यालय',
      'ఆఫీసు', 'ఉద్యోగం', 'జీతం', 'పని', 'సమావేశం',
    ].filter(Boolean),
  },
  {
    name: 'vehicle',
    words: [
      'car', 'bike', 'bicycle', 'scooter', 'vehicle', 'bus', 'train', 'flight', 'metro',
      'auto', 'taxi', 'cab', 'jeep', 'van', 'truck', 'गाड़ी', 'कार', 'बस', 'ट्रेन', 'కారు', 'బైక్', 'బస్సు', 'రైలు', 'వాహనం',
    ],
  },
  {
    name: 'pet',
    words: ['pet', 'pets', 'dog', 'dogs', 'puppy', 'cat', 'cats', 'kitten', 'कुत्ता', 'बिल्ली', 'पालतू', 'కుక్క', 'పిల్లి', 'పెంపుడు'],
  },
  {
    name: 'health',
    words: [
      'hospital', 'doctor', 'medicine', 'clinic', 'health', 'checkup', 'surgery',
      'blood', 'operation', 'अस्पताल', 'दवा', 'इलाज', 'मेडिसिन', 'आपरेशन',
      'ఆసుపత్రి', 'వైద్యుడు', 'మందు', 'ఆరోగ్యం', 'ఆపరేషన్',
    ],
  },
];

const exactly = (word) => word.normalize('NFC').toLowerCase();
const singularish = (word) => (word.length > 3 ? word.replace(/ies$/, 'y').replace(/([^saeiou])s$/, '$1') : word);

/** word -> every other word in its groups (union when a word belongs to several). */
const byWord = new Map();
/** A soundalike index for words the recogniser may spell differently. */
const bySound = new Map();

for (const group of GROUPS) {
  for (const keyword of group.words) {
    const key = exactly(keyword);
    if (key.includes(' ')) continue; // Queries arrive word by word; skip phrases.
    for (const other of group.words) {
      const value = exactly(other);
      if (value === key || value.includes(' ')) continue;
      const bucket = byWord.get(key) ?? new Set();
      bucket.add(value);
      byWord.set(key, bucket);
    }
    const sound = soundKey(toLatin(key));
    if (sound.length >= 4) {
      const bucket = bySound.get(sound) ?? new Set();
      bucket.add(key);
      bySound.set(sound, bucket);
    }
  }
}

const cache = new Map();

/**
 * Words that can stand in for the spoken one when searching deeply.
 * An exact hit is best; otherwise the same-sounding spelling may still connect
 * "devudu" with "devuda" the way people actually say it.
 */
export function relatedWords(spoken) {
  const key = exactly(spoken);
  if (cache.has(key)) return cache.get(key);

  const found = new Set();
  const add = (bucket) => bucket?.forEach((word) => { if (word !== key) found.add(word); });

  add(byWord.get(key));
  add(byWord.get(singularish(key)));
  const sound = soundKey(toLatin(key));
  if (sound.length >= 4) add(bySound.get(sound));

  const related = [...found];
  cache.set(key, related);
  return related;
}
