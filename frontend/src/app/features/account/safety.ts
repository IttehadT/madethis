/*
 * Guest reports collect a handle and a fixed reason only.
 * The review URL asks the server for a restricted, paginated queue.
 * The URL chooses the view. Only Spring can grant access to the data.
 * Signal values let Angular render errors, progress and confirmation.
 * A second click binds a decision to the selected claim.
 * Never repeat a change automatically after an uncertain response.
 * Refresh the queue after each decision so cleanup status stays current.
 */
import { Component, inject, signal } from '@angular/core';
import { ActivatedRoute } from '@angular/router';
import { AccountApi } from './account-api';

/** This projection deliberately excludes account contacts and mailbox data. */
interface Case {
  id: string;
  handle: string;
  revision: number;
  status: 'ACTIVE' | 'SUSPENDED';
  reasons: string;
}

@Component({
  selector: 'app-safety',
  templateUrl: './safety.html',
  styleUrl: './settings.scss',
})
export class Safety {
  private readonly api = inject(AccountApi);
  // A report URL is a hint for an editable form. Never submit it or trust it as ownership proof.
  private readonly suggested = inject(ActivatedRoute).snapshot.queryParamMap.get('handle') ?? '';
  protected readonly handle = /^[a-z0-9][a-z0-9-]{1,30}[a-z0-9]$/.test(this.suggested)
    ? this.suggested
    : '';
  protected readonly admin =
    inject(ActivatedRoute).snapshot.paramMap.get('screen') === 'moderation';
  protected readonly health = signal<{
    metrics: Record<string, number | boolean>;
    alerts: string[];
  } | null>(null);
  protected readonly items = signal<Case[]>([]);
  protected readonly pending = signal<{ item: Case; action: string; reason: string } | null>(null);
  protected readonly busy = signal(false);
  protected readonly note = signal('');
  protected readonly error = signal('');

  constructor() {
    if (this.admin) void this.load(); // Guests never request the queue.
  }

  protected async load(after = ''): Promise<void> {
    this.health.set(null); // Never retain operational details after a failed refresh.
    this.items.set([]); // Do not show stale reports if access was revoked.
    this.pending.set(null);
    this.error.set('');
    try {
      this.health.set(
        await this.api.get<{ metrics: Record<string, number | boolean>; alerts: string[] }>(
          'admin/operations',
        ),
      );
      this.items.set(
        await this.api.get<Case[]>(
          'admin/reports' + (after ? '?after=' + encodeURIComponent(after) : ''),
        ),
      );
    } catch (error) {
      this.error.set(this.api.explain(error));
    }
  }

  protected async report(event: Event, form: HTMLFormElement): Promise<void> {
    event.preventDefault(); // Only the explicit submission sends a reason to the API.
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    this.note.set('');
    try {
      await this.api.post('public/reports', Object.fromEntries(new FormData(form))); // The API adds CSRF proof.
      form.reset();
      this.note.set('Report received. Thank you for letting us know.');
    } catch (error) {
      this.error.set(this.api.explain(error));
    } finally {
      this.busy.set(false);
    }
  }

  protected async decide(): Promise<void> {
    const decision = this.pending(); // Capture once before the asynchronous work.
    if (!decision || this.busy()) return;
    const { item, action, reason } = decision;
    this.busy.set(true);
    this.pending.set(null);
    this.note.set('');
    try {
      await this.api.post(
        'admin/handles/' + item.id + '/' + action,
        action === 'suspend'
          ? { confirmed: true, reason }
          : { confirmed: true, revision: item.revision },
      );
      this.note.set('Decision recorded.');
      await this.load();
    } catch (error) {
      this.error.set(
        this.api.explain(error) + ' Check that provider cleanup has finished before restoring.',
      );
    } finally {
      this.busy.set(false);
    }
  }
}
