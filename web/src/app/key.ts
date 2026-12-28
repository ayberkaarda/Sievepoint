import type { HttpInterceptorFn } from '@angular/common/http';
import { HttpErrorResponse } from '@angular/common/http';
import { inject, Injector } from '@angular/core';
import { tap } from 'rxjs';
import { Session } from './session';

/** Sends the key with every call of the API, and ends the session when the service does not accept it any more. */
export const withKey: HttpInterceptorFn = (request, next) => {
  // The session asks the API itself, so it cannot be there before this function is.
  const session = inject(Injector).get(Session);
  const key = session.key();
  if (key === null || !request.url.startsWith('/v1/')) return next(request);
  return next(request.clone({ setHeaders: { Authorization: `Bearer ${key}` } })).pipe(
    tap({
      error: (error: unknown) => {
        // An answer to an old key says nothing about the new one.
        if (error instanceof HttpErrorResponse && error.status === 401 && session.key() === key)
          session.end();
      },
    }),
  );
};
