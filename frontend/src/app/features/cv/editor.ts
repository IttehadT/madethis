/*
 * This lazy route runs only when the owner opens the CV editor.
 * AccountApi supplies the session proof. The browser never sends an owner ID.
 * The form is the editable state and the document signal drives the preview.
 * The latest confirmed revision travels outside the CV itself.
 * A failed request leaves the in-memory edits and the saved revision intact.
 * The mobile layout switches panels without discarding any control or text.
 * No CV content goes into the URL, browser storage or application logs.
 */
import { Component, computed, inject, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { AccountApi } from '../account/account-api';
import { Entries } from './entries';
import { merge } from 'rxjs';
import { CvDocument, Draft } from './document';
import { CvSheet } from './sheet';

@Component({
  selector: 'app-cv-editor',
  imports: [ReactiveFormsModule, CvSheet],
  templateUrl: './editor.html',
  styleUrl: './editor.scss',
})
export class Editor {
  private readonly api = inject(AccountApi);
  private readonly fb = inject(NonNullableFormBuilder); // Reset text controls to strings, never null.
  readonly document = signal<CvDocument | null>(null);
  readonly entries = new Entries();
  readonly collections = computed(() => [
    'links' as const,
    ...(this.document()?.settings.order ?? []),
  ]);
  readonly preview = signal(false);
  readonly error = signal('');
  readonly busy = signal(false);
  readonly dirty = signal(false);
  private revision = 0;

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
    void this.load();
  }

  /** Hydrate all fields together. Loading a revision must never trigger a write. */
  async load(): Promise<void> {
    this.error.set('');
    try {
      const draft = await this.api.get<Draft>('cv');
      this.revision = draft.revision;
      this.personal.patchValue(draft.document.personal, { emitEvent: false });
      this.entries.load(draft.document);
      this.document.set(draft.document);
      this.dirty.set(false);
    } catch {
      this.error.set('Could not open this draft. Check your connection or sign in again.');
    }
  }

  /** Replace the preview snapshot without modifying the previous request's object. */
  edit(next: CvDocument): void {
    this.document.set(next);
    this.dirty.set(true);
    this.error.set('');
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
      !document ||
      this.busy() ||
      !this.dirty() ||
      this.personal.invalid ||
      this.entries.form.invalid
    )
      return;
    this.busy.set(true);
    this.error.set('');
    try {
      const saved = await this.api.write<Draft>('PUT', 'cv', {
        expectedRevision: this.revision,
        document,
      });
      this.revision = saved.revision;
      if (document === this.document()) this.dirty.set(false);
    } catch (failure) {
      this.error.set(
        failure instanceof HttpErrorResponse && failure.status === 409
          ? 'A newer draft exists. Your edits remain in this tab.'
          : 'Save failed. Check the fields and your connection, then retry.',
      );
    } finally {
      this.busy.set(false);
    }
  }
}
