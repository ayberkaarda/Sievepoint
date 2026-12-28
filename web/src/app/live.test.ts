import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Failure } from '../api/failure';
import { live, type Live } from './live';

const key = signal<string | undefined>('a');
const load = vi.fn((asked: string) => Promise.resolve(`${asked}${String(load.mock.calls.length)}`));

@Component({ selector: 'sp-test', template: '{{ it.value() }}' })
class Page {
  readonly it: Live<string> = live(key, load, () => 5_000);
}

describe('What is kept up to date', () => {
  let page: Page;
  const hide = (hidden: boolean) => {
    vi.spyOn(document, 'hidden', 'get').mockReturnValue(hidden);
    document.dispatchEvent(new Event('visibilitychange'));
  };

  beforeEach(async () => {
    vi.useFakeTimers();
    key.set('a');
    load.mockClear();
    const fixture = TestBed.createComponent(Page);
    page = fixture.componentInstance;
    fixture.detectChanges();
    await vi.advanceTimersByTimeAsync(0);
  });
  afterEach(() => {
    vi.restoreAllMocks();
    vi.useRealTimers();
  });

  it('is loaded at once and again after some time', async () => {
    expect(page.it.value()).toBe('a1');
    await vi.advanceTimersByTimeAsync(5_000);
    expect(page.it.value()).toBe('a2');
  });

  it('is not loaded while the tab is hidden, and at once when somebody looks again', async () => {
    hide(true);
    await vi.advanceTimersByTimeAsync(60_000);
    expect(load).toHaveBeenCalledTimes(1);
    hide(false);
    await vi.advanceTimersByTimeAsync(0);
    expect(load).toHaveBeenCalledTimes(2);
  });

  it('stays when a later request fails', async () => {
    load.mockRejectedValueOnce(new Failure(0, 'unreachable', 'The server cannot be reached.'));
    await vi.advanceTimersByTimeAsync(5_000);
    expect(page.it.value()).toBe('a1');
    expect(page.it.trouble()?.code).toBe('unreachable');
    await vi.advanceTimersByTimeAsync(5_000);
    expect(page.it.trouble()).toBeUndefined();
  });

  it('is never replaced by an answer to an older question', async () => {
    let late: (value: string) => void = () => undefined;
    load.mockReturnValueOnce(new Promise((resolve) => (late = resolve)));
    const asked = page.it.refresh();
    page.it.set('after a change');
    late('before the change');
    await asked;
    expect(page.it.value()).toBe('after a change');
  });

  it('begins again with another key', async () => {
    key.set('b');
    TestBed.tick();
    expect(page.it.value()).toBeUndefined();
    await vi.advanceTimersByTimeAsync(0);
    expect(page.it.value()).toBe('b2');
  });
});
