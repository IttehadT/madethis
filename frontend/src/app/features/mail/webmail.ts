/*
 * An owner opens the mailbox from their private dashboard.
 * Angular signals hold the current folder, page and optional full message.
 * No inbox data goes into browser storage, analytics or the public site.
 * Only the server chooses the alias and verifies forwarding.
 * The busy flag prevents two clicks racing to replace the current view.
 * Refresh reads authoritative state when a network result is unclear.
 * A separate customer email address change stays under account security.
 */
import { Component, inject, input, signal, DestroyRef } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { Compose, type Source } from './compose'; // update: A draft lives only while the editor is open.
import { AccountApi } from '../account/account-api';

/** The provider's verification progress and combined storage consumption. */
interface Route {
  address: string;
  state: string;
  destination: string | null;
  revision: number;
  enabled: boolean;
  simulated: boolean;
  sending: boolean; // The server reports relay readiness independently of forwarding.
  invited: boolean;
  mailUsed: boolean;
  usage: { messages: number; bytes: number; pruned: number };
}

/** Opening a row explicitly fetches additional private fields. */
interface Row {
  id: string;
  peer: string;
  subject: string;
  createdAt: string;
  readAt: string | null;
  delivery: string;
}
interface Message extends Row {
  body: string;
  omitted: boolean;
  replyTo: string | null;
  folder: string;
}
interface Page {
  items: Row[];
  more: boolean;
}

@Component({
  selector: 'app-webmail',
  templateUrl: './webmail.html',
  styleUrls: ['../account/settings.scss', './webmail.scss'],
  imports: [DatePipe, DecimalPipe, Compose],
})
export class Webmail {
  private readonly api = inject(AccountApi); // Reuse one CSRF token per browser session.
  private readonly life = inject(DestroyRef);
  readonly recent = input.required<boolean>();
  readonly route = signal<Route | null>(null);
  readonly list = signal<Page>({ items: [], more: false });
  readonly message = signal<Message | null>(null);
  readonly busy = signal(false);
  readonly editor = signal<{ source: Source | null } | null>(null);
  readonly error = signal('');
  readonly confirm = signal('');
  folder = 'inbox';
  page = 0;
  private timer?: ReturnType<typeof setTimeout>;

  constructor() {
    this.life.onDestroy(() => clearTimeout(this.timer)); // Stop polling after sign-out or release.
  }

  /** Always restore the buttons after a failed read, expired session or refused mutation. */
  async run(work: () => Promise<void>): Promise<void> {
    if (this.busy()) return;
    clearTimeout(this.timer);
    this.busy.set(true);
    this.error.set('');
    try {
      await work();
    } catch (error) {
      this.error.set(this.api.explain(error));
    } finally {
      this.busy.set(false);
    }
  }

  /** Poll only transitional states for a short interval. Manual refresh stays available. */
  async refresh(remaining = 5): Promise<void> {
    const route = await this.api.get<Route>('webmail/email');
    this.route.set(route);
    const pending =
      ['ACTIVATING', 'DISABLING'].includes(route.state) ||
      (route.simulated && route.state === 'VERIFYING' && !route.invited);
    if (pending && remaining > 0 && !this.life.destroyed) {
      this.timer = setTimeout(() => void this.run(() => this.refresh(remaining - 1)), 2000);
    }
    if (route.mailUsed && !pending) await this.browse(this.folder, this.page);
  }

  reload(): void {
    void this.run(() => this.refresh());
  }

  /** The revision ties the confirmation to the destination currently shown. */
  mutate(action: string, destination = ''): void {
    const route = this.route();
    if (!route) return;
    void this.run(async () => {
      if (action === 'enable' || action === 'disable') {
        await this.api.write(action === 'enable' ? 'PUT' : 'DELETE', 'webmail/email', {
          confirmed: true,
          revision: route.revision,
        });
      } else {
        await this.api.post(
          'webmail/email/' + action,
          action === 'destination' ? { destination } : {},
        );
      }
      this.confirm.set('');
      if (action === 'sample') {
        this.folder = 'inbox';
        this.page = 0;
      }
      await this.refresh();
      if (action === 'simulate' && this.route()?.state === 'VERIFYING' && !this.life.destroyed) {
        this.timer = setTimeout(() => this.reload(), 3000);
      }
    });
  }

  /** The page cursor advances only after a successful response. */
  private async browse(folder: string, page: number): Promise<void> {
    const list = await this.api.get<Page>('webmail/mail?folder=' + folder + '&page=' + page);
    if (page > 0 && !list.items.length) return this.browse(folder, page - 1);
    this.list.set(list);
    this.message.set(null);
    this.confirm.set('');
    this.page = page;
    this.folder = folder;
  }

  show(folder: string, page = 0): void {
    void this.run(() => this.browse(folder, page));
  }

  open(row: Row): void {
    void this.run(async () => {
      const path = 'webmail/mail/' + row.id;
      const message = await this.api.get<Message>(path);
      if (!message.readAt) await this.api.write('PATCH', path, { read: true });
      this.message.set(message);
    });
  }

  change(id: string, remove: boolean): void {
    void this.run(async () => {
      const path = 'webmail/mail/' + id;
      if (remove) await this.api.write('DELETE', path, { confirmed: true });
      else await this.api.write('PATCH', path, { read: false });
      this.confirm.set('');
      // Read state cannot change usage. Only deletion needs a fresh quota summary.
      if (remove) await this.refresh();
      else await this.browse(this.folder, this.page);
    });
  }

  /** A 202 response means the server has reserved one slot. Reload its status. */
  sent(): void {
    this.editor.set(null);
    this.folder = 'sent';
    this.page = 0;
    this.reload();
  }
}
