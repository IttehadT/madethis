/*
 * These choices are part of the private draft and follow its autosave rules.
 * Opening the panel does not send personal information to a public endpoint.
 * The owner sees the exact filtered CV returned by the private preview API.
 * Compare the revision and object identity before accepting an asynchronous result.
 * An edit immediately invalidates any previous consent, even before the next save.
 * Share the CV sheet with the editor so formatting and link behavior stay consistent.
 * The parent remains the sole writer of in-memory draft state.
 */
import { Component, computed, inject, input, output, signal } from '@angular/core';
import { AccountApi } from '../account/account-api';
import { CvDocument, Draft } from './document';
import { CvSheet } from './sheet';

/** The photo key is available to this authenticated view only. */
interface Review extends Draft {
  photo: string | null;
  ready: boolean;
}

@Component({
  selector: 'app-cv-sharing',
  imports: [CvSheet],
  templateUrl: './sharing.html',
  styleUrl: './sharing.scss',
})
export class Sharing {
  readonly document = input.required<CvDocument>();
  readonly revision = input.required<number>();
  readonly saving = input.required<boolean>();
  readonly changed = output<CvDocument>(); // Send changes back through the same debounce as text fields.
  private readonly api = inject(AccountApi);
  readonly fields = [
    ['personal.fullName', 'Full name'],
    ['personal.headline', 'Headline'],
    ['personal.summary', 'Summary'],
    ['personal.location', 'Location'],
    ['personal.email', 'Email'],
    ['personal.phone', 'Phone'],
    ['personal.links', 'Links'],
    ['personal.photoId', 'Profile photo'],
    ['experience', 'Experience'],
    ['education', 'Education'],
    ['projects', 'Projects'],
    ['skills', 'Skills'],
    ['additional', 'Additional'],
  ] as const;
  readonly opened = signal(false); // Closed panels should not duplicate the editor's form labels.
  readonly message = signal('');
  readonly busy = signal(false);
  readonly confirmed = signal(false);
  private readonly reviewed = signal<{ source: CvDocument; preview: Review } | null>(null);
  readonly view = computed(() => {
    const result = this.reviewed();
    return result &&
      result.source === this.document() &&
      this.revision() === result.preview.revision &&
      !this.saving()
      ? result.preview
      : null;
  });

  /** Toggle one setting without touching the rest of the form. */
  choose(field: string, checked: boolean): void {
    const current = this.document();
    const settings = { ...current.settings };
    if (field === 'indexable') settings.indexable = checked;
    else
      settings.publicFields = checked
        ? [...settings.publicFields, field]
        : settings.publicFields.filter((key) => key !== field);
    this.message.set('');
    this.changed.emit({ ...current, settings });
  }

  /** Read only the saved projection. Refuse to approve a different tab's revision. */
  async review(): Promise<void> {
    if (this.saving() || this.busy()) return;
    const source = this.document();
    this.reviewed.set(null);
    this.confirmed.set(false);
    this.message.set('');
    this.busy.set(true);
    try {
      const preview = await this.api.get<Review>('cv/preview');
      if (preview.revision !== this.revision() || this.document() !== source) {
        this.message.set('The draft changed. Review the latest saved version first.');
        return;
      }
      this.reviewed.set({ source, preview });
    } catch (error) {
      this.message.set(this.api.explain(error));
    } finally {
      this.busy.set(false);
    }
  }
}
