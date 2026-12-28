import { DestroyRef, DOCUMENT, effect, inject, signal, untracked, type Signal } from '@angular/core';
import { Failure } from '../api/failure';

/** Something from the API that is kept up to date. */
export interface Live<T> {
  /** The newest answer. It stays when a later request fails. */
  readonly value: Signal<T | undefined>;
  readonly trouble: Signal<Failure | undefined>;
  refresh(): Promise<void>;
  /** The answer to a change is newer than anything that was asked before. */
  set(value: T): void;
}

/**
 * Loads whenever the key changes, and again after some time. A hidden tab asks for nothing and catches up when somebody
 * looks at it again.
 *
 * @param key undefined if there is nothing to load
 * @param every milliseconds until the next time, or nothing to load only once
 */
export function live<K, T>(
  key: () => K | undefined,
  load: (key: K) => Promise<T>,
  every: (value: T | undefined) => number | undefined = () => undefined,
): Live<T> {
  const document = inject(DOCUMENT);
  const value = signal<T | undefined>(undefined);
  const trouble = signal<Failure | undefined>(undefined);
  let current: K | undefined;
  let run = 0;
  let timer: ReturnType<typeof setTimeout> | undefined;

  const wait = () => {
    clearTimeout(timer);
    const pause = every(untracked(value));
    if (current !== undefined && pause !== undefined && !document.hidden) {
      timer = setTimeout(() => void refresh(), pause);
    }
  };

  const refresh = async () => {
    if (current === undefined) return;
    const mine = ++run;
    clearTimeout(timer);
    try {
      const answer = await load(current);
      if (mine !== run) return;
      value.set(answer);
      trouble.set(undefined);
    } catch (error) {
      if (mine !== run) return;
      trouble.set(Failure.of(error));
    }
    wait();
  };

  effect(() => {
    const next = key();
    untracked(() => {
      if (next === current) return;
      current = next;
      run++;
      clearTimeout(timer);
      value.set(undefined);
      trouble.set(undefined);
      void refresh();
    });
  });

  const seen = () => {
    if (document.hidden) clearTimeout(timer);
    else if (every(untracked(value)) !== undefined) void refresh();
  };
  document.addEventListener('visibilitychange', seen);
  inject(DestroyRef).onDestroy(() => {
    run++;
    current = undefined;
    clearTimeout(timer);
    document.removeEventListener('visibilitychange', seen);
  });

  return {
    value: value.asReadonly(),
    trouble: trouble.asReadonly(),
    refresh,
    set: (answer) => {
      run++;
      value.set(answer);
      trouble.set(undefined);
      wait();
    },
  };
}
