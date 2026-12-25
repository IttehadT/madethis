/*
 * The signed-in account page contains one private website dashboard.
 * Spring identifies the owner from the current session, never a route parameter.
 * A suggested spelling from public search is just a convenience for this tab.
 * Only a deliberate submission may spend a claim attempt.
 * The response is a website address with no published content at this stage.
 * Reload authoritative state after a collision or an uncertain network outcome.
 * Reuse the account client's CSRF handling and the settings page styles.
 */
import { Component, inject, signal } from '@angular/core'; // Angular component metadata and reactive state.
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
  status: 'ACTIVE' | 'SUSPENDED' | 'CLEANUP' | 'UNCLAIMED'; // State of this claim.
}

@Component({
  selector: 'app-handle-dashboard', // Mounted by the signed-in settings view.
  templateUrl: './handle-dashboard.html', // Native form, status and website link.
  styleUrl: './settings.scss', // Share the same input, button and focus styling.
})
export class HandleDashboard {
  private readonly api = inject(AccountApi); // One session-aware client.
  protected readonly state = signal<Dashboard | null>(null); // Never display unowned controls until the GET succeeds.
  protected readonly busy = signal(false); // Block repeated clicks during a request.
  protected readonly error = signal(''); // A failure remains readable until the next deliberate action.
  protected suggestion = ''; // Optional and always editable.

  constructor() {
    try {
      this.suggestion = sessionStorage.getItem('suggestedHandle') ?? ''; // Read only the value from this tab.
      sessionStorage.removeItem('suggestedHandle'); // Do not carry it into another account later.
    } catch {
      this.suggestion = ''; // Browsers without storage can type directly.
    }
    void this.load(); // Begin loading without blocking the rest of the account page.
  }

  /** A reload is always safe. It cannot repeat a failed write. */
  protected async load(): Promise<void> {
    this.state.set(null); // Remove stale ownership immediately.
    this.error.set(''); // Show a fresh loading message.
    try {
      this.state.set(await this.api.get<Dashboard>('dashboard')); // Read this user's claim, if any.
    } catch (failure) {
      this.error.set(this.api.explain(failure)); // Never display raw exception text.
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
      this.state.set({ website, status: 'ACTIVE' }); // A 201 means the hosted claim committed.
    } catch (failure) {
      const status = failure instanceof HttpErrorResponse ? failure.status : 0; // A network failure has no HTTP status.
      if (status === 409 || status === 403 || !status || status >= 500) {
        await this.load(); // Another tab or a lost response might have changed ownership.
        if (!this.state() || this.state()?.website) return; // Display the authoritative read or its failure.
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
}
