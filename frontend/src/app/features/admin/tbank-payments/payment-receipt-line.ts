import type { PaymentReceiptView } from '../../../core/payments.api';
import { formatBankMoment } from './bank-attention-actions';

/**
 * The receipt line of a payment on the «Банк» page. Nothing is marked by hand: a bank payment has the receipt the
 * bank sends itself, a card transfer has the file the client sent to the recorded chat. A line is a hint where to
 * look, never a proof of payment.
 */
export interface PaymentReceiptLine {
  text: string;
  hint: string;
  icon: string;
  tone: 'known' | 'quiet';
}

const PLATFORM_LABELS: Record<string, string> = {
  WHATSAPP: 'WhatsApp',
  TELEGRAM: 'Telegram',
  MAX: 'MAX'
};

export function paymentReceiptLine(receipt: PaymentReceiptView | null | undefined): PaymentReceiptLine | null {
  if (!receipt) {
    return null;
  }
  if (receipt.kind === 'BANK_EMAIL') {
    const email = (receipt.email ?? '').trim();
    if (!email) {
      return null;
    }
    return {
      text: `Чек клиенту отправляет банк: ${email}`,
      hint: 'Кассовый чек формирует и отправляет на e-mail плательщика сам банк. '
        + 'Подтверждение банка по каждому чеку система пока не записывает.',
      icon: 'mark_email_read',
      tone: 'known'
    };
  }
  if (receipt.kind === 'CLIENT_FILE') {
    const platform = PLATFORM_LABELS[(receipt.platform ?? '').toUpperCase()] ?? '';
    const when = receipt.fileAt ? formatBankMoment(receipt.fileAt) : '';
    const where = [when === '—' ? '' : when, platform].filter(Boolean).join(' · ');
    return {
      text: where ? `Клиент прислал файл в чат: ${where}` : 'Клиент прислал файл в чат',
      hint: 'В записанной переписке компании есть картинка или документ от клиента, присланные после выдачи '
        + 'реквизитов. Откройте чат и проверьте, чек ли это.',
      icon: 'attach_file',
      tone: 'known'
    };
  }
  if (receipt.kind === 'CLIENT_NO_FILE') {
    return {
      text: 'Файлов от клиента в чате нет',
      hint: 'В записанной переписке компании нет картинки или документа от клиента после выдачи реквизитов. '
        + 'Чек могли прислать менеджеру лично.',
      icon: 'speaker_notes_off',
      tone: 'quiet'
    };
  }
  return null;
}
