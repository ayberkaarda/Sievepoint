import { count, euro, many, parse, times } from './number';

describe('numbers', () => {
  it('groups thousands', () => {
    expect(count(0)).toBe('0');
    expect(count(999)).toBe('999');
    expect(count(1_234_567)).toBe('1,234,567');
  });

  it('shows cents as euros', () => {
    expect(euro(5)).toBe('€0.05');
    expect(euro(64_000)).toBe('€640.00');
    expect(euro(135_099)).toBe('€1,350.99');
    expect(euro(10_000_000_000)).toBe('€100,000,000.00');
  });

  it('knows one and many', () => {
    expect(many(1, 'payment')).toBe('1 payment');
    expect(many(0, 'payment')).toBe('0 payments');
  });

  it('leaves nothing out of a percentage', () => {
    expect(times(500)).toBe('5');
    expect(times(499)).toBe('4.99');
    expect(times(501)).toBe('5.01');
    expect(times(1230)).toBe('12.3');
    expect(times(1_234_567)).toBe('12,345.67');
  });

  it('reads what people type, and refuses what is not clear', () => {
    expect(parse(' 1,000.50 ')).toBe(1000.5);
    expect(parse('1000')).toBe(1000);
    for (const text of ['', '1.000,50', '1,00', '-5', '1e3', 'ten']) expect(parse(text)).toBeUndefined();
  });
});
