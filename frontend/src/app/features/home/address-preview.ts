/*
 * update: Ask Spring about one name when the visitor submits this form.
 * Angular keeps keystrokes private and cancels stale lookups on edits.
 * Only the backend decides which spellings and reserved names are valid.
 * Its canonical answer drives the website preview and next action.
 * The parent supplies the installation domain through a required input.
 * A search never grants ownership or creates an account.
 * Network failures and throttling must never look like availability.
 */
import { HttpClient, HttpErrorResponse } from '@angular/common/http'; // Same-origin reads and status codes.
import { Component, computed, DestroyRef, inject, input, signal } from '@angular/core'; // Reactive view state.
import { FormControl, ReactiveFormsModule } from '@angular/forms'; // Keep typed input separate from results.
import { Subscription } from 'rxjs'; // Unsubscribing cancels a pending HTTP request.

/** Public search reveals no owner. Invalid names have a null handle. */
interface Availability {
  valid: boolean; // Passed the shared Java policy.
  handle: string | null; // Canonical database spelling, when valid.
  available: boolean; // Advisory until a successful claim.
}

@Component({
  selector: 'app-address-preview', // The main page uses this tag.
  imports: [ReactiveFormsModule], // Enable the formControl binding.
  templateUrl: './address-preview.html', // The visible form and feedback.
  styleUrl: './address-preview.scss', // Scoped styles.
})
export class AddressPreview {
  readonly domain = input.required<string>(); // Always supplied from the public configuration.
  private readonly http = inject(HttpClient); // Angular provides the shared HTTP client.
  private pending?: Subscription; // There can be at most one outstanding request.
  protected readonly name = new FormControl('', { nonNullable: true }); // Keep the raw candidate intact.
  protected readonly answer = signal<Availability | null>(null); // null means no current answer.
  protected readonly busy = signal(false); // Prevent duplicate submissions.
  protected readonly error = signal(''); // Temporary failure message, distinct from invalid input.
  protected readonly website = computed(
    () => (this.answer()?.handle ?? 'samira') + '.' + this.domain(),
  );

  constructor() {
    inject(DestroyRef).onDestroy(() => this.pending?.unsubscribe()); // Cancel a lookup when leaving the page.
  }

  /** Editing invalidates the old answer immediately, even when the response is still in flight. */
  protected clear(): void {
    this.pending?.unsubscribe(); // A late response must not replace newer input.
    this.answer.set(null); // Return to the example.
    this.busy.set(false); // The new spelling can now be submitted.
    this.error.set(''); // Dismiss the previous failure.
  }

  /** Carry a suggestion through sign-in in this tab. The dashboard still requires an explicit claim. */
  protected remember(): void {
    const answer = this.answer(); // Read the current reply just once.
    if (answer?.available && answer.handle) {
      try {
        sessionStorage.setItem('suggestedHandle', answer.handle); // No credential or ownership proof.
      } catch {
        // Storage may be disabled. The account form also supports entering the name manually.
        this.error.set('Enter your name again after signing in.');
      }
    }
  }

  /** Encode user input as one query value. A GET carries no claim authority. */
  protected search(event: Event): void {
    event.preventDefault(); // Avoid native navigation and address-bar history.
    if (this.busy()) return; // Reject double submissions including Enter.
    this.clear(); // Remove any previous success before retrying.
    this.busy.set(true); // Announce progress until the request settles.
    this.pending = this.http
      .get<Availability>('/api/v1/handles/availability', {
        params: { handle: this.name.value }, // The client safely encodes the query.
        timeout: 6000, // A stalled search must eventually become retryable.
      })
      .subscribe({
        next: (reply) => {
          this.answer.set(reply); // Render the same canonical name the server checked.
          this.busy.set(false); // Allow another manual search.
        },
        error: (failure: HttpErrorResponse) => {
          this.busy.set(false); // Restore the button on failure too.
          this.error.set(
            failure.status === 429
              ? 'Search limit reached. Try again in a minute.'
              : 'Search is unavailable. Please try again.',
          );
        },
      });
  }
}
