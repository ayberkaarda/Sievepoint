import { Component, computed, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Api } from '../api/api';
import { live } from '../app/live';
import { Session } from '../app/session';
import { Who } from '../app/who';
import { Circumstances } from '../cases/circumstances';
import { explained } from '../cases/explained';
import { Reasons } from '../cases/reasons';
import { Freshness } from '../ui/freshness';
import { Loading } from '../ui/loading';
import { euro } from '../words/number';
import { lead } from '../words/sentences';
import { moment } from '../words/time';

/** Any decision with its reasons, also for a key that may not see cases. */
@Component({
  selector: 'sp-payment-page',
  imports: [Circumstances, Freshness, Loading, Reasons, RouterLink, Who],
  template: `
    <main id="main" class="page" tabindex="-1">
      @if (explained.value(); as it) {
        <h1 class="lead">{{ lead(it.decision) }}</h1>
        <p class="ids">
          <span>{{ it.decision.transactionId }}</span>, customer
          <span>{{ it.decision.customerId }}</span><span class="wide">, card {{ it.decision.cardId }}</span>
        </p>
        <sp-reasons [decision]="it.decision" [limits]="it.limits" [rules]="it.rules" />
        <sp-circumstances [decision]="it.decision" />
        @if (session.analyst()) {
          <p class="also">
            <a [routerLink]="['/cases', it.decision.transactionId]">Look for a case about it</a>
          </p>
        }
      } @else if (explained.trouble()?.status === 404) {
        <h1 class="lead">There is no such payment.</h1>
        <p class="more">Nobody has decided about {{ id() }}. It may still be on its way.</p>
      } @else {
        <sp-loading what="The payment" [trouble]="explained.trouble()" (again)="explained.refresh()" />
      }
    </main>
    <section class="panel" aria-label="Payments of the same customer">
      <div class="panel-head">
        <h2>{{ customer() ?? 'Payments' }}</h2>
        <sp-freshness [trouble]="others.trouble()" />
      </div>
      <ol class="rows">
        @for (one of others.value(); track one.transactionId) {
          <li>
            <a
              class="row"
              [routerLink]="['/payments', one.transactionId]"
              [class.on]="one.transactionId === id()"
              [attr.aria-current]="one.transactionId === id() ? 'true' : null"
            >
              <span class="first"
                ><span>{{ euro(one.amountCents) }}</span> <span>{{ one.score }}</span></span
              >
              <span class="second"
                ><span class="place">{{ one.city }}, {{ moment(one.occurredAt) }}</span>
                <span class="outcome">{{ one.outcome }}</span></span
              >
            </a>
          </li>
        }
      </ol>
      @if (others.value()) {
        <p class="foot">Up to 12 of the newest payments of this customer.</p>
      }
      <sp-who />
    </section>
  `,
})
export class PaymentPage {
  private readonly api = inject(Api);
  protected readonly session = inject(Session);
  readonly id = input.required<string>();

  protected readonly explained = explained(() => this.id());
  protected readonly customer = computed(() => this.explained.value()?.decision.customerId);
  protected readonly others = live(this.customer, async (customer) =>
    (await this.api.decisionsOf(customer)).slice(0, 12),
  );

  protected readonly lead = lead;
  protected readonly euro = euro;
  protected readonly moment = (iso: string) => moment(iso);
}
