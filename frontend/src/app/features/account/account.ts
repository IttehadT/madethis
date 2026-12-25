/*
 * This standalone component renders an account form for the selected route.
 * Native inputs provide keyboard support, browser validation and password autofill.
 * The submit event reads the fields only when the visitor confirms the action.
 * A signal tells Angular when to disable submission or show the next step.
 * Success messages describe what the server actually acknowledged.
 * An email request always has the same result for a new and an existing address.
 * No form writes passwords or verification tokens to persistent browser storage.
 */
import { Component, inject, signal } from '@angular/core'; // Local reactive view state.
import { ActivatedRoute } from '@angular/router'; // Read the screen from the account URL.
import { AccountApi } from './account-api'; // The shared request and CSRF policy.

@Component({ selector: 'app-account', templateUrl: './account.html', styleUrl: './account.scss' })
export class Account {
  private readonly api = inject(AccountApi); // Submit only to the application host.
  protected readonly screen = inject(ActivatedRoute).snapshot.paramMap.get('screen'); // A single page per navigation.
  protected readonly busy = signal(false); // Prevent duplicate clicks while waiting.
  protected readonly note = signal(''); // Announce successful actions.
  protected readonly error = signal(''); // Keep errors separate from success.

  protected readonly profile = signal<{ email: string } | null>(null); // Private data appears only after authorization.

  constructor() {
    if (this.screen === 'settings' || this.screen === 'login') {
      this.api
        .get<{ email: string }>('me')
        .then((member) => {
          if (this.screen === 'login') location.replace('/account/settings');
          else this.profile.set(member); // An authenticated request selects its own owner.
        })
        .catch((error) => {
          if (this.screen === 'settings') this.error.set(this.api.explain(error));
        });
    }
  }

  /** Cancel native navigation synchronously so the URL cannot contain form values. */
  protected async submit(event: Event, form: HTMLFormElement, action: string): Promise<void> {
    event.preventDefault(); // Must run before the first await.
    if (this.busy()) return;
    this.busy.set(true); // Lock the form until the response arrives.
    this.error.set('');
    const fields = new FormData(form); // Read only this form's controls.
    const email = String(fields.get('email') ?? '');
    const password = String(fields.get('password') ?? '');
    try {
      if (action === 'login') {
        await this.api.post('login', { email, password }); // The server rotates the cookie after success.
        location.replace('/account/settings');
      } else if (action === 'logout') {
        await this.api.logout(); // Spring invalidates the server session.
      } else if (action === 'reset') {
        await this.api.redeem(action, password);
        this.note.set('Sign in again with your new password. All previous sessions have ended.');
      } else if (action === 'confirm') {
        await this.api.redeem(action, password); // The server spends the token only here.
        this.note.set('Your email is verified and your password is set.');
      } else {
        await this.api.post(action, { email }); // Both signup and resend are generic.
        this.note.set(
          'If this address is eligible, a link will arrive shortly. Check your spam folder or try again later.',
        );
      }
      form.reset(); // Clear sensitive values when the action succeeds.
    } catch (error) {
      this.error.set(this.api.explain(error)); // Never display an exception or submitted value.
    } finally {
      this.busy.set(false); // A rejected request must leave the form usable.
    }
  }
}
