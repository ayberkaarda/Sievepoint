import { inject } from '@angular/core';
import { Router, UrlSegment, type CanActivateFn, type Routes, type UrlMatcher } from '@angular/router';
import { CasesPage } from '../cases/cases-page';
import { PaymentPage } from '../payments/payment-page';
import { ReplaysPage } from '../replays/replays-page';
import { RulePage } from '../rules/rule-page';
import { RulesPage } from '../rules/rules-page';
import { SignInPage } from '../sign-in/sign-in-page';
import { NoSuchPage } from './no-such-page';
import { Session } from './session';

const signedIn: CanActivateFn = (_, state) => {
  const session = inject(Session);
  // If the key could not be checked, the page says so in place of everything else.
  if (session.me() ?? session.trouble()) return true;
  return inject(Router).createUrlTree(['/sign-in'], {
    queryParams: state.url === '/' ? {} : { to: state.url },
  });
};

const analyst: CanActivateFn = () =>
  inject(Session).analyst() ? true : inject(Router).createUrlTree(['/rules']);

/** One route for the list and for one of it, so that the list stays when somebody opens another one. */
function withOne(path: string): UrlMatcher {
  return (segments) => {
    const [first, id] = segments;
    if (first?.path !== path || segments.length > 2) return null;
    return { consumed: segments, posParams: { id: id ?? new UrlSegment('', {}) } };
  };
}

export const routes: Routes = [
  { path: 'sign-in', title: 'Sign in, Sievepoint', component: SignInPage },
  {
    path: '',
    canActivate: [signedIn],
    children: [
      { path: '', pathMatch: 'full', redirectTo: () => inject(Session).home() },
      { matcher: withOne('cases'), title: 'Cases, Sievepoint', component: CasesPage, canActivate: [analyst] },
      { path: 'payments/:id', title: 'Payment, Sievepoint', component: PaymentPage },
      { path: 'rules', title: 'Rules, Sievepoint', component: RulesPage },
      {
        matcher: ([first, id, last, ...more]) =>
          first?.path === 'rules' && id && (last === undefined || last.path === 'new') && more.length === 0
            ? {
                consumed: last ? [first, id, last] : [first, id],
                posParams: { id, ...(last ? { add: last } : {}) },
              }
            : null,
        title: 'Rules, Sievepoint',
        component: RulePage,
      },
      {
        matcher: withOne('replays'),
        title: 'Replays, Sievepoint',
        component: ReplaysPage,
        canActivate: [analyst],
      },
      { path: '**', title: 'No such page, Sievepoint', component: NoSuchPage },
    ],
  },
];
