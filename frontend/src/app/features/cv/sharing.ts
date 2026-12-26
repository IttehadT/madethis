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

/** A server-issued key changes whenever the current approval becomes stale. */
interface Target {
  key: string;
  handle: string;
  published: boolean;
}

/** The photo key is available to this authenticated view only. */
/** The server binds the exact action to an expiring client grant. */
interface Proposal {
  id: string;
  publish: boolean;
  revision: number | null;
  expiresAt: string;
}
interface Review extends Draft {
  pending: Proposal | null;
  target: Target | null;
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
  readonly site = signal<Target | null>(null);
  readonly pending = signal<Proposal | null>(null);
  readonly withdrawing = signal(false);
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

  /** Load the live website separately so withdrawal still works with unfinished edits. */
  async toggle(open: boolean): Promise<void> {
    this.opened.set(open);
    this.reviewed.set(null);
    this.confirmed.set(false);
    this.withdrawing.set(false);
    if (!open || this.busy()) return;
    this.busy.set(true);
    try {
      const latest = await this.api.get<Review>('cv/preview');
      this.site.set(latest.target);
      this.pending.set(latest.pending);
    } catch (error) {
      this.message.set(this.api.explain(error));
    } finally {
      this.busy.set(false);
    }
  }

  /** Send the observed version and decision only. Spring reconstructs the public document. */
  async decide(publish: boolean): Promise<void> {
    const review = this.view();
    const target = publish ? review?.target : this.site();
    if (
      !target ||
      this.busy() ||
      (publish ? !this.confirmed() || !review?.ready : !this.withdrawing())
    )
      return;
    this.busy.set(true);
    this.message.set('');
    try {
      // Only attach a request when this button matches the displayed proposal.
      const proposal = this.pending();
      const site = await this.api.post<Target>(publish ? 'cv/publish' : 'cv/unpublish', {
        key: target.key,
        expectedRevision: publish ? review?.revision : null,
        confirmed: true,
        requestId: proposal?.publish === publish ? proposal.id : null,
      });
      this.site.set(site);
      this.pending.set(null);
      this.message.set(
        site.published
          ? 'Website published. Future edits stay private until you replace this copy.'
          : 'Website unpublished. Your private draft is unchanged.',
      );
    } catch (error) {
      this.message.set(
        this.api.explain(error) + ' Review the current website before trying again.',
      );
    } finally {
      this.reviewed.set(null);
      this.confirmed.set(false);
      this.withdrawing.set(false);
      this.busy.set(false);
    }
  }

  /** Toggle one setting without touching the rest of the form. */
  /** A decline consumes just the displayed question and invalidates any checked consent. */
  async decline(id: string): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    try {
      await this.api.post('cv/decline', { id });
      this.pending.set(null);
      this.message.set('Request declined. Your website is unchanged.');
    } catch (error) {
      this.message.set(this.api.explain(error) + ' Reopen this panel to refresh.');
    } finally {
      this.reviewed.set(null);
      this.confirmed.set(false);
      this.withdrawing.set(false);
      this.busy.set(false);
    }
  }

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
      this.site.set(preview.target);
      this.pending.set(preview.pending);
      this.reviewed.set({ source, preview });
    } catch (error) {
      this.message.set(this.api.explain(error));
    } finally {
      this.busy.set(false);
    }
  }
}
