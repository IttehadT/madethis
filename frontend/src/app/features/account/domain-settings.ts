/*
 * The website owner chooses a destination, reviews the server preview, then confirms.
 * Keep form input local to this component. A preview never writes provider records.
 * The server remembers the exact choice and checks its revision at confirmation.
 * Show the most recent verified records separately from the owner's pending choice.
 * Poll only a handful of times for pending work. Never auto-submit a failed write.
 * The simulator reports provider acceptance without claiming a public DNS change.
 * Cancel timers when navigation or release removes the panel.
 */
import { Component, DestroyRef, inject, input, signal } from '@angular/core'; // Reactive view state and cleanup.
import { HttpErrorResponse } from '@angular/common/http'; // Distinguish capacity and validation problems.
import { FormsModule } from '@angular/forms'; // Bind the small target form to local fields.
import { AccountApi } from './account-api'; // Same-origin client with CSRF protection.

/** A display record can never carry a provider ID or credential. */
interface Entry {
  type: 'CNAME' | 'A' | 'AAAA' | 'TXT';
  name: string;
  value: string;
}

/** A brief snapshot of the owner's current job, including the previous verified records. */
interface DomainStatus {
  state: 'HOSTED' | 'PENDING' | 'ACCEPTED' | 'ACTIVE' | 'FAILED';
  action: 'HOSTED' | 'EXTERNAL' | 'RELEASE' | 'SUSPEND';
  desired: Entry[];
  observed: Entry[];
  simulated: boolean;
  enabled: boolean;
  error: string | null;
  attempts: number;
}

/** Server-rendered values stay fixed on the confirmation screen. */
interface Preview {
  previewId: string;
  name: string;
  records: Entry[];
  effect: string;
}

@Component({
  selector: 'app-domain-settings',
  imports: [FormsModule],
  templateUrl: './domain-settings.html',
  styleUrls: ['./settings.scss', './domain-settings.scss'],
})
export class DomainSettings {
  readonly published = input(false); // Initial state comes from the authenticated website dashboard.
  private readonly api = inject(AccountApi);
  private readonly life = inject(DestroyRef); // A late response must not restart a destroyed timer.
  private timer?: ReturnType<typeof setTimeout>;
  private generation = 0; // Ignore older reads after a more recent confirmation.
  protected readonly status = signal<DomainStatus | null>(null);
  protected readonly preview = signal<Preview | null>(null);
  protected readonly editing = signal(false);
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  protected addresses = false; // Offer aliases or a pair of addresses, never both.
  protected cname = '';
  protected ipv4 = '';
  protected ipv6 = '';
  protected verification = '';

  constructor() {
    this.life.onDestroy(() => clearTimeout(this.timer));
    void this.refresh(); // No provider call is made by a dashboard read.
  }

  /** Only a new explicit read or confirmation can start another polling budget. */
  protected async refresh(remaining = 6): Promise<void> {
    clearTimeout(this.timer);
    const generation = ++this.generation;
    try {
      const state = await this.api.get<DomainStatus>('domain');
      if (this.life.destroyed || generation !== this.generation) return;
      this.status.set(state);
      if (remaining && (state.state === 'PENDING' || state.state === 'ACCEPTED')) {
        this.timer = setTimeout(() => void this.refresh(remaining - 1), 3000);
      }
    } catch (failure) {
      if (generation === this.generation) this.error.set(this.api.explain(failure));
    }
  }

  protected edit(rows: Entry[]): void {
    const value = (type: Entry['type']) => rows.find((row) => row.type === type)?.value ?? '';
    this.cname = value('CNAME'); // Reuse the last request on retry, keeping every field editable.
    this.ipv4 = value('A');
    this.ipv6 = value('AAAA');
    this.addresses = Boolean(this.ipv4 || this.ipv6);
    this.verification = value('TXT');
    this.error.set('');
    this.editing.set(true);
  }

  protected cancel(): void {
    this.error.set('');
    this.preview.set(null); // Discard the ID locally. Only a new preview can be confirmed here.
    this.editing.set(false);
  }

  protected async review(hosted = false): Promise<void> {
    if (this.busy()) return;
    const target = {
      cname: this.addresses ? null : this.cname.trim() || null,
      ipv4: this.addresses ? this.ipv4.trim() || null : null,
      ipv6: this.addresses ? this.ipv6.trim() || null : null,
      verification: this.verification.trim() || null,
    };
    this.busy.set(true);
    this.error.set('');
    try {
      const body = hosted ? { mode: 'HOSTED' } : { mode: 'EXTERNAL', target };
      this.preview.set(await this.api.post<Preview>('preview', body)); // Use only values echoed by Spring.
    } catch (failure) {
      this.error.set(this.message(failure));
    } finally {
      this.busy.set(false);
    }
  }

  protected async confirm(): Promise<void> {
    const approval = this.preview();
    if (!approval || this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    try {
      await this.api.confirmDomain(approval.previewId); // One deliberate PUT for this preview.
      this.cancel();
    } catch (failure) {
      this.preview.set(null); // After any ambiguous reply, inspect the latest state before retrying.
      this.error.set(this.message(failure));
    } finally {
      await this.refresh();
      this.busy.set(false);
    }
  }

  private message(failure: unknown): string {
    if (failure instanceof HttpErrorResponse) {
      switch (failure.error?.code) {
        case 'INVALID_DNS':
          return 'Use a public hostname or public IP address. Check your verification ID.';
        case 'DNS_CAPACITY':
          return 'No DNS capacity is available. Your previous settings are unchanged.';
        case 'PREVIEW_REQUIRED':
        case 'VERSION_CONFLICT':
          return 'The preview expired or the website changed. Review it again.';
      }
    }
    return this.api.explain(failure);
  }
}
