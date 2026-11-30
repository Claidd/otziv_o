import { paymentReceiptLine } from './payment-receipt-line';

describe('receipt line of a payment', () => {
  it('names the e-mail the bank sends the receipt of a bank payment to', () => {
    const line = paymentReceiptLine({ kind: 'BANK_EMAIL', email: ' client@example.ru ' });

    expect(line?.text).toBe('Чек клиенту отправляет банк: client@example.ru');
    expect(line?.tone).toBe('known');
    expect(line?.hint).toContain('сам банк');
  });

  it('says when and where the client sent a file for a card transfer', () => {
    const line = paymentReceiptLine({ kind: 'CLIENT_FILE', fileAt: '2026-11-28T12:40:00', platform: 'WHATSAPP' });

    expect(line?.text).toBe('Клиент прислал файл в чат: 28.11 12:40 · WhatsApp');
    expect(line?.tone).toBe('known');
    expect(line?.hint).toContain('проверьте, чек ли это');
  });

  it('keeps the file line readable without a moment or with an unknown messenger', () => {
    expect(paymentReceiptLine({ kind: 'CLIENT_FILE' })?.text).toBe('Клиент прислал файл в чат');
    expect(paymentReceiptLine({ kind: 'CLIENT_FILE', fileAt: 'нет даты', platform: 'SIGNAL' })?.text)
      .toBe('Клиент прислал файл в чат');
    expect(paymentReceiptLine({ kind: 'CLIENT_FILE', fileAt: '2026-11-28T12:40:00', platform: 'telegram' })?.text)
      .toBe('Клиент прислал файл в чат: 28.11 12:40 · Telegram');
  });

  it('says quietly that the recorded chat has no file, and why that is not a verdict', () => {
    const line = paymentReceiptLine({ kind: 'CLIENT_NO_FILE' });

    expect(line?.text).toBe('Файлов от клиента в чате нет');
    expect(line?.tone).toBe('quiet');
    expect(line?.hint).toContain('могли прислать менеджеру лично');
  });

  it('shows nothing when nothing is known', () => {
    expect(paymentReceiptLine(null)).toBeNull();
    expect(paymentReceiptLine(undefined)).toBeNull();
    expect(paymentReceiptLine({ kind: 'BANK_EMAIL', email: '  ' })).toBeNull();
    expect(paymentReceiptLine({ kind: 'BANK_EMAIL' })).toBeNull();
    expect(paymentReceiptLine({ kind: 'SOMETHING_NEW' })).toBeNull();
  });
});
