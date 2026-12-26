/*
 * This view loads private settings only after the server authorizes this browser.
 * The profile contains public revocation handles and the minimum display fields.
 * A fresh password or provider check makes sensitive actions available briefly.
 * The server checks that deadline again on every protected request.
 * A child output sends provider intent to the shared consent screen.
 * After each accepted write we read the authoritative profile again.
 * Failures stay visible and a failed write is never automatically repeated.
 */
import { Component, inject, input, output, signal, viewChild } from '@angular/core'; // Standalone component and reactive state.
import { DatePipe } from '@angular/common'; // Display a server timestamp in the browser's local time.
import { HttpErrorResponse } from '@angular/common/http'; // Recognize expired authorization safely.
import { HandleDashboard } from './handle-dashboard'; // update: Show the private website above security settings.
import { AccountApi } from './account-api'; // One CSRF-aware client for the entire account feature.

/** Fields chosen by the server for an exact, expiring DNS decision. */
interface Proposal {
  id: string; // A reference, never a credential.
  name: string; // The current, owned hostname.
  destination: string; // A canonical record value or HOSTED.
  effect: string; // What will happen after approval.
  expiresAt: string; // Use the server deadline, even across a page refresh.
  simulated: boolean;
}

/** Public session handles allow revocation without exposing a secret cookie. */
interface Device {
  id: string;
  kind: 'BROWSER' | 'MCP';
  method: string;
  lastSeen: string;
  expiresAt: string; // The access deadline is independent of last activity.
  client: string; // Public client ID for MCP grants.
  permissions: string; // Exact scope names from this connection's consent.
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
  protected readonly setup = signal<{ resource: string; client: string; local: boolean } | null>(
    null,
  );
  private readonly dashboard = viewChild(HandleDashboard); // Refresh the existing DNS view after approval.
  protected readonly proposals = signal<Proposal[]>([]); // A single active claim can have one request.
  protected readonly busy = signal(false);
  protected readonly message = signal('');
  protected readonly error = signal('');
  protected readonly alternate = signal(false); // The second fixed provider account is useful for linking exercises.
  protected readonly deleting = signal(false); // Only an explicit second confirmation submits erasure.
  protected readonly pending = signal<{ action: 'revoke' | 'unlink'; value: string } | null>(null); // Review before removal.

  constructor() {
    void this.load(); // Private actions and grants must be refreshed after every change.
  } // No credential is requested until the visitor chooses to recheck.

  // update: A rejected release may also require a fresh server check of this browser's permissions.
  protected async load(): Promise<void> {
    try {
      this.proposals.set([]); // Never keep a proposal from a prior session.
      const profile = await this.api.get<Profile>('me'); // One server snapshot of the current devices.
      this.profile.set(profile);
      // Accounts without a connected DNS client have no proposals. Save their limited request budget.
      if (
        profile.devices.some(
          (device) =>
            device.kind === 'MCP' && device.permissions.split(',').includes('dns:request'),
        )
      )
        await this.review();
    } catch (err) {
      this.profile.set(null); // Do not leave stale private information on screen.
      this.error.set(this.api.explain(err));
    }
  }

  /** A disabled server has no setup route. Keep disconnect controls available in either case. */
  protected readonly setupMessage = signal('Loading connection details…');
  protected async connectionInfo(open: boolean): Promise<void> {
    if (!open || this.setup()) return; // Fetch once, only when someone actually opens the instructions.
    try {
      this.setup.set(
        await this.api.get<{ resource: string; client: string; local: boolean }>('connections'),
      );
    } catch (err) {
      this.setupMessage.set(
        err instanceof HttpErrorResponse && err.status === 404
          ? 'MCP is disabled on this installation.'
          : this.api.explain(err),
      );
    }
  }

  /** A failed read must leave the rest of Settings usable, including revocation. */
  private async review(): Promise<void> {
    try {
      this.proposals.set(await this.api.get<Proposal[]>('connections/actions'));
    } catch (err) {
      this.error.set(this.api.explain(err));
    }
  }

  /** Send only the reviewed ID and decision. The server binds both to the live account. */
  protected async decide(id: string, confirmed: boolean): Promise<void> {
    if (this.busy()) return; // Ignore a second click until the server responds.
    this.busy.set(true);
    this.error.set('');
    this.message.set('');
    try {
      await this.api.post('connections/actions/' + id, { confirmed }); // Never resend a target from the page.
      this.proposals.set([]); // Both approval and rejection consume the proposal.
      this.message.set(
        confirmed ? 'DNS change queued. Check the domain status below.' : 'DNS request declined.',
      );
      if (confirmed) await this.dashboard()?.load(); // Refresh the domain panel without replaying the decision.
    } catch (err) {
      this.error.set(
        err instanceof HttpErrorResponse && err.status === 409
          ? 'This request changed or expired. Review the latest settings.'
          : this.api.explain(err),
      );
      await this.load(); // Recheck expiry and recent identity after an uncertain outcome.
    } finally {
      this.busy.set(false); // Re-enable controls even after a network error.
    }
  }

  /** Never retry an uncertain deletion. Reload to learn whether the old session is still valid. */
  protected async erase(): Promise<void> {
    if (!this.deleting() || this.busy()) return;
    this.busy.set(true);
    this.deleting.set(false);
    this.error.set('');
    try {
      await this.api.write('DELETE', 'dashboard', { confirmed: true }); // The session identifies this account.
      location.replace('/account/deleted'); // Clear private data from the active page.
    } catch (error) {
      this.error.set(this.api.explain(error));
      await this.load();
    } finally {
      this.busy.set(false);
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
