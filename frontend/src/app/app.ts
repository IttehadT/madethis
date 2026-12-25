/*
 * App is the first component Angular displays.
 * The page starts without an identity and shows a loading message.
 * It asks the backend for the current public settings with one GET.
 * A successful reply updates the tab title, colors, links and preview domain.
 * On failure a retry button repeats the request without inventing a domain.
 * Signals let the template observe changes without manual DOM updates.
 * Destroying this component cancels unfinished work.
 */
import { HttpClient } from '@angular/common/http'; // Angular's client builds the request.
import { Component, DestroyRef, inject, signal } from '@angular/core'; // Bring the component and its state helpers into scope.
import { takeUntilDestroyed } from '@angular/core/rxjs-interop'; // Stop listening when this view goes away.
import { Title } from '@angular/platform-browser'; // Update the text shown in the browser tab.
import { RouterOutlet } from '@angular/router'; // The account feature renders in this placeholder.
import { AddressPreview } from './features/home/address-preview'; // Use the local address form as a child component.

/** Only these public fields cross the HTTP boundary. No deployment settings enter the bundle. */
export interface PublicIdentity {
  // This interface is a compile-time contract for the public JSON.
  baseDomain: string; // Resolved host without a scheme.
  brandName: string; // Text shown when there is no image.
  logoUrl: string | null; // The union allows a path or the absence of a logo.
  colorMode: 'light' | 'dark' | 'system'; // Literal choices prevent misspellings in typed code.
  glassMode: 'auto' | 'solid'; // The solid option removes translucency.
  authorName: string; // Visible footer credit.
  authorUrl: string; // Where the author link points.
  repositoryUrl: string; // Where the code link points.
}

/** Load the installation before rendering the brand or offering an address preview. */
@Component({
  // The decorator connects this class to the template and styles.
  selector: 'app-root', // Angular matches this tag in index.html.
  imports: [AddressPreview, RouterOutlet], // Use a lazy account feature alongside the public preview.
  templateUrl: './app.html', // Resolve markup relative to this source file.
  styleUrl: './app.scss', // Keep page layout scoped to App.
})
export class App {
  protected readonly account = location.pathname.startsWith('/account/'); // Account links use full page navigation.
  // Export the type for the entry point and tests.
  private readonly http = inject(HttpClient); // inject obtains the shared HTTP client.
  private readonly title = inject(Title); // readonly keeps the same service reference.
  private readonly lifetime = inject(DestroyRef); // DestroyRef tracks the lifetime of this view.
  protected readonly identity = signal<PublicIdentity | null>(null); // null means settings have not arrived.
  protected readonly failed = signal(false); // A separate signal distinguishes failure from loading.

  constructor() {
    // Angular invokes this when constructing the component.
    this.load(); // Start the first request immediately.
  }

  /** HTTP emits one reply. Destruction cancels pending work, and retry returns to the loading state. */
  protected load(): void {
    // protected exposes this operation to the template. void returns no value.
    this.failed.set(false); // A retry puts the UI into loading state again.
    this.http // The indented calls form one HTTP pipeline.
      .get<PublicIdentity>('/api/v1/config', { timeout: 6000 }) // Fail after six seconds without a response.
      .pipe(takeUntilDestroyed(this.lifetime)) // Tie subscription cleanup to component destruction.
      .subscribe({
        // Subscribing actually sends the request.
        next: (site) => {
          // The next callback receives a successful reply.
          this.title.setTitle(
            site.brandName + (this.account ? ' • Account' : ' • Address preview'),
          ); // Use the configured brand.
          this.identity.set(site); // The template can now display the page.
        },
        error: () => this.failed.set(true), // Show retry without exposing server details.
      });
  }
}
