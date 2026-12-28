import { Component, computed, input } from '@angular/core';
import type { Failure } from '../api/failure';

/** Next to the title of a panel. If the server is away, it says that what is shown may be old. */
@Component({
  selector: 'sp-freshness',
  template: `<span role="status">{{ text() }}</span>`,
  host: { class: 'freshness', '[class.old]': 'trouble() !== undefined' },
})
export class Freshness {
  readonly trouble = input<Failure>();
  protected readonly text = computed(() => (this.trouble() ? 'Not up to date' : 'Times in UTC'));
}
