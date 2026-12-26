/*
 * This lazy route runs only when the owner opens the CV editor.
 * AccountApi supplies the session proof. The browser never sends an owner ID.
 * The form is the editable state and the document signal drives the preview.
 * The latest confirmed revision travels outside the CV itself.
 * A failed request leaves the in-memory edits and the saved revision intact.
 * The mobile layout switches panels without discarding any control or text.
 * No CV content goes into the URL, browser storage or application logs.
 */
import { Component, computed, inject, signal, HostListener, DestroyRef } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { AccountApi } from '../account/account-api';
import { Entries } from './entries';
import { merge } from 'rxjs';
import { CvDocument, Draft, privatePhoto, themes } from './document';
import { Sharing } from './sharing';
import { Compare } from './compare';
import { CvSheet } from './sheet';

@Component({
  selector: 'app-cv-editor',
  imports: [ReactiveFormsModule, CvSheet, Compare, Sharing],
  templateUrl: './editor.html',
  styleUrl: './editor.scss',
})
export class Editor {
  private readonly api = inject(AccountApi);
  private readonly fb = inject(NonNullableFormBuilder); // Reset text controls to strings, never null.
  readonly document = signal<CvDocument | null>(null);
  readonly privatePhoto = privatePhoto;
  readonly uploading = signal(false);
  readonly photoError = signal('');
  readonly printError = signal(''); // A broken portrait must never silently disappear from an export.
  readonly preparing = signal(false);
  readonly entries = new Entries();
  readonly collections = computed(() => [
    'links' as const,
    ...(this.document()?.settings.order ?? []),
  ]);
  readonly themes = themes;
  readonly preview = signal(false);
  readonly error = signal('');
  readonly busy = signal(false);
  readonly dirty = signal(false);
  revision = 0; // The child must review precisely this saved version.
  readonly base = signal<CvDocument | null>(null);
  readonly paused = signal(false);
  readonly latest = signal<Draft | null>(null);
  private timer?: ReturnType<typeof setTimeout>; // Only the most recent edit has a pending timer.
  private nextWrite = 0;
  private retries = 0;
  private readonly destroy = inject(DestroyRef);

  // Full name is needed for publication. A private draft can begin with any field.
  readonly personal = this.fb.group({
    fullName: ['', Validators.maxLength(120)],
    headline: ['', Validators.maxLength(160)],
    location: ['', Validators.maxLength(120)],
    summary: ['', Validators.maxLength(1500)],
    email: [
      '',
      [Validators.maxLength(254), Validators.pattern(/^[^\s@<>]+@[^\s@<>]+\.[^\s@<>]+$/)],
    ],
    phone: ['', [Validators.maxLength(40), Validators.pattern(/^[+0-9 ().-]+$/)]],
  });

  constructor() {
    // Keep rendering responsive during an outage. Only saving depends on a network.
    merge(this.personal.valueChanges, this.entries.form.valueChanges)
      .pipe(takeUntilDestroyed())
      .subscribe(() => {
        const current = this.document();
        const { links, ...lists } = this.entries.form.getRawValue();
        if (current)
          this.edit({
            ...current,
            ...lists,
            personal: { ...current.personal, ...this.personal.getRawValue(), links },
          });
      });
    this.destroy.onDestroy(() => clearTimeout(this.timer)); // Never submit after leaving the route.
    void this.load();
  }

  /** Save a visual choice as a normal draft edit. The spread retains other fields and their order. */
  layout(choice: Partial<Pick<CvDocument['settings'], 'theme' | 'pageSize'>>): void {
    const cv = this.document(); // Only a loaded document can be edited.
    if (cv) this.edit({ ...cv, settings: { ...cv.settings, ...choice } });
  }

  /** Print the current preview directly, including valid edits still waiting to be saved. */
  async print(pane: HTMLElement): Promise<void> {
    const current = this.document(); // Remember exactly which preview was clicked.
    if (!current || this.paused() || this.uploading() || this.preparing()) return;
    this.preparing.set(true);
    this.printError.set('');
    try {
      // Wait for the private image. A successful HTTP response may still be decoding.
      const image = pane.querySelector('app-cv-sheet img');
      if (image instanceof HTMLImageElement) await image.decode();
      // A session conflict replaces the pane with two sheets. Never print that comparison.
      if (!pane.isConnected || this.paused() || current !== this.document()) {
        this.printError.set('The preview changed. Check it before printing again.');
        return;
      }
      window.print(); // Printing stays local. The browser also offers Save as PDF.
    } catch {
      this.printError.set('Could not prepare this CV. Check that the photo loads and try again.');
    } finally {
      this.preparing.set(false); // Cancelling the dialog must allow a second attempt.
    }
  }

  /** Stage a processed photo. Only a successful revision-checked save replaces the previous one. */
  async upload(input: HTMLInputElement): Promise<void> {
    const file = input.files?.[0];
    input.value = ''; // Let the owner retry the same file after correcting a problem.
    if (!file || this.uploading()) return;
    this.photoError.set('');
    if (
      !['image/jpeg', 'image/png', 'image/webp'].includes(file.type) ||
      file.size > 3 * 1024 * 1024
    ) {
      this.photoError.set('Choose a JPEG, PNG or WebP image up to 3 MiB.');
      return;
    }
    this.uploading.set(true);
    try {
      const { id } = await this.api.write<{ id: string }>('POST', 'media', file);
      if (!this.paused()) this.photo(id);
      else this.photoError.set('Review the newer draft, then choose your photo again.');
    } catch {
      this.photoError.set(
        'Photo could not be saved. Check its format, dimensions and available space.',
      );
    } finally {
      this.uploading.set(false);
    }
  }

  photo(photoId: string | null): void {
    const current = this.document();
    if (current) this.edit({ ...current, personal: { ...current.personal, photoId } });
  }

  /** Hydrate all fields together. Loading a revision must never trigger a write. */
  async load(): Promise<void> {
    this.error.set('');
    try {
      const draft = await this.api.get<Draft>('cv');
      this.install(draft);
    } catch {
      this.error.set('Could not open this draft. Check your connection or sign in again.');
    }
  }

  /** Set all controls without making a server read look like a new edit. */
  private install(draft: Draft): void {
    this.revision = draft.revision;
    this.base.set(draft.document);
    this.personal.patchValue(draft.document.personal, { emitEvent: false });
    this.entries.load(draft.document);
    this.document.set(draft.document);
    this.dirty.set(false);
  }

  /** A rejected revision pauses automatic writes until an explicit comparison finishes. */
  async review(): Promise<void> {
    this.paused.set(true);
    clearTimeout(this.timer);
    this.error.set('');
    try {
      const fresh = await this.api.get<Draft>('cv');
      this.latest.set(fresh);
      window.scrollTo(0, 0);
    } catch {
      this.error.set('Could not load the newer version. Your edits are still in this tab.');
    }
  }

  resolve(document: CvDocument): void {
    const fresh = this.latest();
    if (!fresh) return;
    this.latest.set(null);
    this.paused.set(false);
    this.install({ ...fresh, document });
    this.base.set(fresh.document);
    // A reload returns the exact saved object. A merge creates a new one.
    if (document !== fresh.document) this.edit(document);
  }

  /** Replace the preview snapshot without modifying the previous request's object. */
  edit(next: CvDocument): void {
    this.document.set(next);
    this.dirty.set(true);
    this.error.set('');
    this.retries = 0;
    this.schedule(800);
  }

  /** Delay bursts of typing. Space repeated automatic writes to stay inside the rolling budget. */
  private schedule(delay: number): void {
    clearTimeout(this.timer);
    if (
      this.paused() ||
      this.destroy.destroyed ||
      this.personal.invalid ||
      this.entries.form.invalid
    )
      return;
    this.timer = setTimeout(() => void this.save(), Math.max(delay, this.nextWrite - Date.now()));
  }

  /** Browser navigation would discard local changes. The browser chooses its warning text. */
  @HostListener('window:beforeunload', ['$event'])
  warn(event: BeforeUnloadEvent): void {
    if (this.dirty() || this.uploading()) {
      event.preventDefault();
      event.returnValue = true;
    }
  }

  /** Swap two neighboring sections. Keep the saved array immutable until the write succeeds. */
  moveSection(index: number, delta: number): void {
    const cv = this.document();
    if (!cv) return;
    const order = [...cv.settings.order];
    const to = index + delta;
    if (to < 0 || to >= order.length) return;
    [order[index], order[to]] = [order[to], order[index]];
    this.edit({ ...cv, settings: { ...cv.settings, order } });
  }

  /** Acknowledge only the document sent. Later edits remain visibly unsaved. */
  async save(): Promise<void> {
    const document = this.document();
    if (
      this.paused() ||
      !document ||
      this.busy() ||
      !this.dirty() ||
      this.personal.invalid ||
      this.entries.form.invalid
    )
      return;
    clearTimeout(this.timer);
    this.nextWrite = Date.now() + 2050;
    this.busy.set(true);
    this.error.set('');
    try {
      const saved = await this.api.write<Draft>('PUT', 'cv', {
        expectedRevision: this.revision,
        document,
      });
      this.revision = saved.revision;
      this.base.set(saved.document);
      this.retries = 0;
      if (document === this.document()) this.dirty.set(false);
      else this.schedule(800); // A newer edit arrived during the request. Use the newly confirmed revision.
    } catch (failure) {
      const status = failure instanceof HttpErrorResponse ? failure.status : 0;
      if (status === 409) {
        await this.review();
      } else if (status === 429) {
        this.error.set('Save limit reached. Retrying in one minute.');
        this.nextWrite = Date.now() + 60000;
        this.schedule(60000);
      } else if ((!status || status >= 500) && this.retries < 2) {
        this.error.set('Connection interrupted. Retrying your save…');
        this.schedule(2000 * ++this.retries);
      } else {
        this.error.set(
          status === 413
            ? 'The CV is too large. Shorten it before saving again.'
            : status === 403
              ? 'Your session ended. Sign in again in another tab, then retry.'
              : 'Save failed. Check the fields and your connection, then retry.',
        );
      }
    } finally {
      this.busy.set(false);
    }
  }
}
