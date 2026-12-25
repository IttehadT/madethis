import { HttpClient } from '@angular/common/http';
import { Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Title } from '@angular/platform-browser';
import { AddressPreview } from './features/home/address-preview';

/** Only these public fields cross the HTTP boundary. No deployment settings enter the bundle. */
export interface PublicIdentity {
  baseDomain: string;
  brandName: string;
  logoUrl: string | null;
  colorMode: 'light' | 'dark' | 'system';
  glassMode: 'auto' | 'solid';
  authorName: string;
  authorUrl: string;
  repositoryUrl: string;
}

/** Load the installation before rendering the brand or offering an address preview. */
@Component({
  selector: 'app-root',
  imports: [AddressPreview],
  templateUrl: './app.html',
  styleUrl: './app.scss',
})
export class App {
  private readonly http = inject(HttpClient);
  private readonly title = inject(Title);
  private readonly lifetime = inject(DestroyRef);
  protected readonly identity = signal<PublicIdentity | null>(null);
  protected readonly failed = signal(false);

  constructor() {
    this.load();
  }

  /** HTTP emits one reply. Destruction cancels pending work, and retry returns to the loading state. */
  protected load(): void {
    this.failed.set(false);
    this.http
      .get<PublicIdentity>('/api/v1/config', { timeout: 6000 })
      .pipe(takeUntilDestroyed(this.lifetime))
      .subscribe({
        next: (site) => {
          this.title.setTitle(site.brandName + ' • Address preview');
          this.identity.set(site);
        },
        error: () => this.failed.set(true),
      });
  }
}
