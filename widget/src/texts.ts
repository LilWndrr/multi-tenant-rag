export interface Texts {
  title: string;
  open: string;
  close: string;
  welcome: string;
  placeholder: string;
  send: string;
  notice: string;
  searching: string;
  sources: string;
  source: (number: number) => string;
  closeSource: string;
  retry: string;
  unreachable: string;
  refused: string;
  limited: (seconds: number) => string;
  limitedToday: (hours: number) => string;
  unfinished: string;
}

const en: Texts = {
  title: 'Ask a question',
  open: 'Open chat',
  close: 'Close chat',
  welcome: 'Ask a question and get an answer from our documents, with its sources.',
  placeholder: 'Your question',
  send: 'Send',
  notice: "Please don't type personal information.",
  searching: 'Searching the documents…',
  sources: 'Sources',
  source: (number) => `Source ${number}`,
  closeSource: 'Close source',
  retry: 'Try again',
  unreachable: "The chat can't be reached right now. Check your connection and try again.",
  refused: "The chat isn't available on this website.",
  limited: (seconds) => `Too many questions right now. Try again in ${seconds} ${seconds === 1 ? 'second' : 'seconds'}.`,
  limitedToday: (hours) => `The chat has reached its limit for today. Try again in about ${hours} ${hours === 1 ? 'hour' : 'hours'}.`,
  unfinished: 'The answer could not be finished.',
};

const tr: Texts = {
  title: 'Soru sorun',
  open: 'Sohbeti aç',
  close: 'Sohbeti kapat',
  welcome: 'Sorunuzu yazın; belgelerimizden kaynaklarıyla birlikte yanıtlayalım.',
  placeholder: 'Sorunuz',
  send: 'Gönder',
  notice: 'Lütfen kişisel bilgi yazmayın.',
  searching: 'Belgelerde aranıyor…',
  sources: 'Kaynaklar',
  source: (number) => `Kaynak ${number}`,
  closeSource: 'Kaynağı kapat',
  retry: 'Tekrar dene',
  unreachable: 'Sohbete şu anda ulaşılamıyor. Bağlantınızı kontrol edip tekrar deneyin.',
  refused: 'Sohbet bu web sitesinde kullanılamıyor.',
  limited: (seconds) => `Şu anda çok fazla soru soruldu. ${seconds} saniye sonra tekrar deneyin.`,
  limitedToday: (hours) => `Sohbet bugünkü sınırına ulaştı. Yaklaşık ${hours} saat sonra tekrar deneyin.`,
  unfinished: 'Yanıt tamamlanamadı.',
};

// "tr-TR" is Turkish too; every language without texts of its own gets English
export function textsFor(language: string): Texts & { language: string } {
  return language.toLowerCase().split('-')[0] === 'tr' ? { ...tr, language: 'tr' } : { ...en, language: 'en' };
}
