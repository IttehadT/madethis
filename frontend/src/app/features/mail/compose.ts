/*
 * This standalone editor keeps one private draft in component memory.
 * A reply offers only addresses on the opened message.
 * The owner must choose explicitly when Reply-To differs.
 * The server validates the draft and returns the actual envelope pair.
 * Keep an immutable snapshot during review, separate from editable fields.
 * Discarding closes the editor and removes the snapshot.
 * A preview never sends a message or consumes a delivery slot.
 */
import { Component, OnInit, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AccountApi } from '../account/account-api';

/** Only an incoming message can supply these reply choices. */
export interface Source {
  id: string;
  peer: string;
  replyTo: string | null;
  subject: string;
}
interface Draft {
  to: string;
  subject: string;
  body: string;
  replyToMessage: string | null;
}
interface Review {
  from: string;
  to: string;
  revision: number;
}

@Component({
  selector: 'app-compose',
  imports: [FormsModule],
  templateUrl: './compose.html',
  styleUrls: ['../account/settings.scss', './compose.scss'],
})
export class Compose implements OnInit {
  private readonly api = inject(AccountApi);
  readonly source = input.required<Source | null>();
  readonly queued = output<void>();
  consent = false;
  readonly discarded = output<void>();
  readonly review = signal<{ draft: Draft; envelope: Review; key: string } | null>(null);
  readonly error = signal('');
  readonly busy = signal(false);
  to = '';
  subject = '';
  body = '';

  ngOnInit(): void {
    const original = this.source();
    if (!original) return;
    this.subject = ('Re: ' + original.subject).slice(0, 200);
    if (!original.replyTo || original.replyTo === original.peer) this.to = original.peer;
  }

  /** A successful preview is the only transition into the recipient review. */
  async preview(): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    const draft = {
      to: this.to,
      subject: this.subject,
      body: this.body,
      replyToMessage: this.source()?.id ?? null,
    };
    try {
      const envelope = await this.api.post<Review>('webmail/mail/preview', draft);
      this.consent = false;
      this.review.set({ draft, envelope, key: crypto.randomUUID() }); // One key survives all retries of this exact review.
    } catch (error) {
      this.error.set(this.api.explain(error));
    } finally {
      this.busy.set(false);
    }
  }

  /** A failed response keeps the same key. A new draft gets a different one. */
  async send(): Promise<void> {
    const item = this.review();
    if (!item || !this.consent || this.busy()) return;
    this.busy.set(true);
    try {
      await this.api.write(
        'POST',
        'webmail/mail/send',
        {
          draft: item.draft,
          revision: item.envelope.revision,
          confirmed: true,
          consent: this.consent,
        },
        item.key,
      );
      this.queued.emit(); // The parent loads Sent to display the latest outcome.
    } catch (error) {
      this.error.set(this.api.explain(error) + ' Check Sent before starting another message.');
    } finally {
      this.busy.set(false);
    }
  }
}
