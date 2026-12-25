/*
 * This view loads private settings only after the server authorizes this browser.
 * The profile contains public revocation handles and the minimum display fields.
 * A fresh password or provider check makes sensitive actions available briefly.
 * The server checks that deadline again on every protected request.
 * A child output sends provider intent to the shared consent screen.
 * After each accepted write we read the authoritative profile again.
 * Failures stay visible and a failed write is never automatically repeated.
 */
import { Component, inject, input, output, signal } from '@angular/core'; // Standalone component and reactive state.
import { DatePipe } from '@angular/common'; // Display a server timestamp in the browser's local time.
import { HttpErrorResponse } from '@angular/common/http'; // Recognize expired authorization safely.
import { HandleDashboard } from './handle-dashboard'; // update: Show the private website above security settings.
import { AccountApi } from './account-api'; // One CSRF-aware client for the entire account feature.

/** Public session handles allow revocation without exposing a secret cookie. */
interface Device {
  id: string;
  kind: 'BROWSER' | 'MCP';
  method: string;
  lastSeen: string;
  current: boolean;
}

/** The password flag describes availability only. No password or hash is sent to the page. */
interface Profile {
  email: string;
  password: boolean;
  recent: boolean;
  methods: string[];
  devices: Device[];
}

@Component({
  selector: 'app-settings',
  imports: [DatePipe, HandleDashboard],
  templateUrl: './settings.html',
  styleUrl: './settings.scss',
})
export class Settings {
  readonly providers = input.required<string[]>(); // The server decides which choices are available.
  readonly choose = output<{ provider: string; action: string; alternate: boolean }>(); // Ask the parent to start consent.
  private readonly api = inject(AccountApi);
  protected readonly profile = signal<Profile | null>(null); // Null while loading or after session expiry.
  protected readonly busy = signal(false);
  protected readonly message = signal('');
  protected readonly error = signal('');
  protected readonly alternate = signal(false); // The second fixed provider account is useful for linking exercises.
  protected readonly pending = signal<{ action: 'revoke' | 'unlink'; value: string } | null>(null); // Review before removal.

  constructor() {
    void this.load();
  } // No credential is requested until the visitor chooses to recheck.

  // update: A rejected release may also require a fresh server check of this browser's permissions.
  protected async load(): Promise<void> {
    try {
      this.profile.set(await this.api.get<Profile>('me')); // Always use the server's own view of linked accounts.
    } catch (err) {
      this.profile.set(null); // Do not leave stale private information on screen.
      this.error.set(this.api.explain(err));
    }
  }

  protected name(method: string): string {
    return method === 'github'
      ? 'GitHub'
      : method === 'google'
        ? 'Google'
        : method === 'password'
          ? 'Password'
          : 'MCP';
  }

  protected provider(method: string, action: string): void {
    this.choose.emit({ provider: method, action, alternate: this.alternate() }); // No email or subject override.
  }

  protected submit(event: Event, form: HTMLFormElement, action: 'reauth' | 'email'): void {
    event.preventDefault(); // Never put secrets into a browser query string.
    const field = action === 'reauth' ? 'password' : 'email';
    const value = String(new FormData(form).get(field) ?? '');
    form.reset(); // Clear the submitted field immediately.
    void this.save(action, { [field]: value }); // Computed property names build the exact request record.
  }

  protected confirm(): void {
    const item = this.pending();
    if (!item) return; // Only a displayed confirmation can trigger a removal.
    this.pending.set(null);
    void this.save(
      item.action,
      item.action === 'unlink' ? { provider: item.value } : { grant: item.value },
    );
  }

  protected async save(action: string, body: object): Promise<void> {
    if (this.busy()) return; // Protect against a second click during the first request.
    this.busy.set(true);
    this.error.set('');
    this.message.set('');
    try {
      if (action === 'logout') {
        await this.api.logout();
        return;
      }
      await this.api.post(action, body);
      this.message.set(
        action === 'email'
          ? 'Open the confirmation link in this browser within 30 minutes. Your current address still works.'
          : action === 'reauth'
            ? 'Identity confirmed. Sensitive changes are available for five minutes.'
            : action === 'unlink'
              ? 'Sign-in method removed. Other sessions have ended.'
              : 'Access revoked.',
      );
      await this.load(); // Recompute active grants and available methods after the transaction.
    } catch (err) {
      this.error.set(this.api.explain(err));
      if (err instanceof HttpErrorResponse && (err.status === 428 || err.status === 403))
        await this.load();
    } finally {
      this.busy.set(false);
    }
  }
}
