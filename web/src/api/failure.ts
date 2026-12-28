import { HttpErrorResponse } from '@angular/common/http';
import type { Problem } from './types';

/** A request that did not work. `code` is for this program and `message` for people. */
export class Failure extends Error {
  constructor(
    /** 0 if there was no answer. */
    readonly status: number,
    readonly code: string,
    message: string,
  ) {
    super(message);
    this.name = 'Failure';
  }

  /** Somebody else was faster, so what is on the screen is not true any more. */
  get conflict(): boolean {
    return this.status === 409;
  }

  /** The answer did not arrive, so nobody knows whether a change was made. */
  get unanswered(): boolean {
    return this.code === 'unreachable';
  }

  static of(error: unknown): Failure {
    if (error instanceof Failure) return error;
    if (error instanceof HttpErrorResponse && error.status > 0) {
      const problem = isProblem(error.error) ? error.error : undefined;
      if (problem) return new Failure(error.status, problem.code, problem.detail);
      if (error.status < 300) {
        return new Failure(error.status, 'unreachable', 'The answer of the server broke off.');
      }
      return error.status >= 502 && error.status <= 504
        ? new Failure(error.status, 'unreachable', 'The server does not answer.')
        : new Failure(
            error.status,
            'unknown',
            `The server answered with an error (${String(error.status)}).`,
          );
    }
    return new Failure(0, 'unreachable', 'The server cannot be reached.');
  }
}

function isProblem(body: unknown): body is Problem {
  return typeof body === 'object' && body !== null && 'code' in body && 'detail' in body;
}
