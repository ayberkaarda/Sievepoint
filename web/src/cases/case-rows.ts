import { Component, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { CaseItem } from '../api/types';
import { euro } from '../words/number';
import { moment } from '../words/time';

/** The lines of the list. Each is a link, so it can be opened in another tab. */
@Component({
  selector: 'sp-case-rows',
  imports: [RouterLink],
  template: `
    <ol class="rows">
      @for (item of items(); track item.transactionId) {
        <li>
          <a
            class="row"
            [routerLink]="['/cases', item.transactionId]"
            queryParamsHandling="preserve"
            [class.on]="item.transactionId === selected()"
            [attr.aria-current]="item.transactionId === selected() ? 'true' : null"
            (click)="picked.emit()"
          >
            <span class="first"
              ><span>{{ euro(item.amountCents) }}</span> <span>{{ item.score }}</span></span
            >
            <span class="second"
              ><span class="place">{{ item.city }}, {{ moment(item.occurredAt) }}</span>
              <span class="outcome">{{ label(item) }}</span></span
            >
          </a>
        </li>
      }
    </ol>
  `,
})
export class CaseRows {
  readonly items = input.required<CaseItem[]>();
  readonly selected = input<string>();
  readonly picked = output();

  protected readonly euro = euro;
  protected readonly moment = (iso: string) => moment(iso);

  protected label(item: CaseItem): string {
    if (item.verdict === null) return item.outcome;
    return item.verdict === 'FRAUD' ? 'Marked fraud' : 'Marked legitimate';
  }
}
