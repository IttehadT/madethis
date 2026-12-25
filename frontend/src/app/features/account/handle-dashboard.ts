/*
 * update: The signed-in account page contains one private website dashboard.
 * Spring identifies the owner from the current session, never a route parameter.
 * A suggested spelling from public search is just a convenience for this tab.
 * Only a deliberate submission may claim a name or release the exact current name.
 * The response is a website address with no published content at this stage.
 * Reload authoritative state after a collision or an uncertain network outcome.
 * Reuse the account client's CSRF handling and the settings page styles.
 */
import { Webmail } from '../mail/webmail'; // update: Load private messages on demand.
import { DomainSettings } from './domain-settings'; // update: Owner-only DNS panel.
import { DatePipe } from '@angular/common'; // Format the server deadline in the owner's time zone.
import { Component, DestroyRef, inject, input, output, signal } from '@angular/core'; // Angular component metadata and reactive state.
import { HttpErrorResponse } from '@angular/common/http'; // Recognize safe status codes.
import { AccountApi } from './account-api'; // Shared private GET and protected POST operations.

/** An address is distinct from a published page. The server derives the URL from configuration. */
interface Website {
  handle: string; // Canonical spelling.
  publicUrl: string; // The configured public destination.
  desiredMode: 'HOSTED' | 'EXTERNAL'; // What the owner requested.
  appliedMode: 'HOSTED' | 'EXTERNAL'; // Last applied route.
  published: boolean; // Only an explicit snapshot can set this to true.
}

/** An empty account still has a successful dashboard response. */
interface Dashboard {
  website: Website | null; // null means no current ownership.
  claimAfter: string | null; // Only a future deadline prevents a new claim.
  status: 'ACTIVE' | 'SUSPENDED' | 'CLEANUP' | 'UNCLAIMED'; // State of this claim.
}

@Component({
  imports: [DatePipe, DomainSettings, Webmail], // Template format for a cooldown deadline.
  selector: 'app-handle-dashboard', // Mounted by the signed-in settings view.
  templateUrl: './handle-dashboard.html', // Native form, status and website link.
  styleUrl: './settings.scss', // Share the same input, button and focus styling.
})
export class HandleDashboard {
  readonly recent = input.required<boolean>(); // A UI hint only. Spring checks this again on the write.
  readonly expired = output<void>(); // Let settings reload its identity controls after an expired check.
  protected readonly confirming = signal(false); // A separate confirmation step for an irreversible change.
  private readonly api = inject(AccountApi); // One session-aware client.
  protected readonly state = signal<Dashboard | null>(null); // Never display unowned controls until the GET succeeds.
  protected readonly busy = signal(false); // Block repeated clicks during a request.
  protected readonly error = signal(''); // A failure remains readable until the next deliberate action.
  private readonly life = inject(DestroyRef); // update: Never poll after navigation.
  private cleanupTimer?: ReturnType<typeof setTimeout>;
  protected readonly cleanupFailed = signal(false); // Only a failed withdrawal permits re-confirmation.
  protected suggestion = ''; // Optional and always editable.

  constructor() {
    this.life.onDestroy(() => clearTimeout(this.cleanupTimer)); // A release can outlive the page.
    try {
      this.suggestion = sessionStorage.getItem('suggestedHandle') ?? ''; // Read only the value from this tab.
      sessionStorage.removeItem('suggestedHandle'); // Do not carry it into another account later.
    } catch {
      this.suggestion = ''; // Browsers without storage can type directly.
    }
    void this.load(); // Begin loading without blocking the rest of the account page.
  }

  /** A reload is always safe. It cannot repeat a failed write. */
  protected async load(remaining = 5): Promise<void> {
    clearTimeout(this.cleanupTimer);
    this.cleanupFailed.set(false);
    if (remaining === 5) this.state.set(null); // Keep pending status visible during automatic checks.
    this.error.set(''); // Show a fresh loading message.
    try {
      const state = await this.api.get<Dashboard>('dashboard'); // Read this user's claim, if any.
      this.state.set(state);
      if (state.status === 'CLEANUP' && !this.life.destroyed) {
        // The provider may finish between these reads. A fresh dashboard resolves that race.
        const result = await this.api.get<{ state: string }>('domain').catch((failure: unknown) => {
          if (failure instanceof HttpErrorResponse && failure.status === 409) return null;
          throw failure;
        });
        this.cleanupFailed.set(result?.state === 'FAILED');
        if (!this.life.destroyed && remaining && !this.cleanupFailed()) {
          this.cleanupTimer = setTimeout(() => void this.load(remaining - 1), 3000);
        }
      }
    } catch (failure) {
      this.error.set(this.api.explain(failure)); // Never display raw exception text.
      // fix: If a cleanup read hits the session limit, retry only the GET after the server's delay.
      if (
        failure instanceof HttpErrorResponse &&
        failure.status === 429 &&
        remaining &&
        this.state()?.status === 'CLEANUP' &&
        !this.life.destroyed
      ) {
        const seconds = Number(failure.headers.get('Retry-After'));
        if (seconds >= 1 && seconds <= 60) {
          this.cleanupTimer = setTimeout(() => void this.load(remaining - 1), seconds * 1000 + 250);
        }
      }
    }
  }

  /** Submit exactly one candidate, then display the committed response or recover by reading again. */
  protected async claim(event: Event, handle: string): Promise<void> {
    event.preventDefault(); // Avoid browser navigation.
    if (this.busy() || this.state()?.status !== 'UNCLAIMED') return; // Only the empty state permits a claim.
    this.busy.set(true); // Disable duplicate submissions.
    this.error.set(''); // Clear any previous warning.
    try {
      const website = await this.api.post<Website>('claim', { handle }); // The body contains no owner ID.
      this.state.set({ website, status: 'ACTIVE', claimAfter: null }); // A 201 means the hosted claim committed.
    } catch (failure) {
      const status = failure instanceof HttpErrorResponse ? failure.status : 0; // A network failure has no HTTP status.
      if (status === 409 || status === 403 || !status || status >= 500) {
        await this.load(); // Another tab or a lost response might have changed ownership.
        if (!this.state() || this.state()?.website || this.state()?.claimAfter) return; // Display the authoritative read or its failure.
      }
      this.error.set(
        status === 400
          ? 'Use 3–32 letters, digits or internal hyphens. System names are reserved.'
          : status === 409
            ? 'That name is unavailable. Try another.'
            : status === 429
              ? 'Claim limit reached. Try again next hour.'
              : this.api.explain(failure),
      ); // Translate only known responses.
    } finally {
      this.busy.set(false); // Restore controls even when the request failed.
    }
  }

  /** Require a deliberate second submission of the exact canonical name. No automatic retry. */
  protected async release(event: Event, typed: string): Promise<void> {
    event.preventDefault(); // Keep the name out of the address bar.
    if (this.busy() || !this.recent() || !this.confirming()) return; // Ignore a duplicate or stale click.
    if (typed !== this.state()?.website?.handle) {
      this.error.set('Enter the exact website name shown below.'); // Give a local correction without sending.
      return;
    }
    this.busy.set(true); // Keep the form stable until the server responds.
    this.error.set('');
    try {
      await this.api.post('release', { handle: typed, confirmed: true }); // Spring rechecks the grant, owner and name.
      await this.load(); // Display the committed deadline, never calculate the wait on the client.
    } catch (failure) {
      const status = failure instanceof HttpErrorResponse ? failure.status : 0; // No status may mean a lost response.
      if (status === 428) this.expired.emit(); // Reopen the parent's security check.
      if (status === 409 || status === 403 || !status || status >= 500) {
        await this.load(); // Check whether the operation already committed before allowing another attempt.
        if (!this.state() || this.state()?.claimAfter) return;
      }
      this.error.set(
        status === 409
          ? 'Release unavailable. Check the current website status.'
          : this.api.explain(failure),
      );
    } finally {
      this.confirming.set(false); // Require another deliberate review on the next attempt.
      this.busy.set(false); // Never leave the controls stuck after failure.
    }
  }
}
