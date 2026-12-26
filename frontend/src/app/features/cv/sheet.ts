/*
 * This component is a pure, read-only view of one CV.
 * It receives a typed value and has no account or network dependencies.
 * It can be reused for the private preview and browser printing.
 * Future public rendering must supply only an approved, filtered snapshot.
 * Angular escapes each text interpolation. No form content becomes HTML.
 * The section order comes from the document, independent of the web layout.
 */
import { Component, input } from '@angular/core';
import { safeLink, titles } from './entries';
import { CvDocument } from './document';

@Component({
  selector: 'app-cv-sheet',
  // Each sheet carries its own theme so a comparison can show two different revisions.
  host: {
    '[attr.data-theme]': 'document().settings.theme',
    '[attr.data-paper]': 'document().settings.pageSize',
  },
  templateUrl: './sheet.html',
  styleUrl: './sheet.scss',
})
export class CvSheet {
  readonly safeLink = safeLink;
  readonly titles = titles;
  /** Join only nonempty fields so partial drafts never show dangling punctuation. */
  join(...values: string[]): string {
    return values.filter((value) => value.trim()).join(' · ');
  }
  period(start: string, end: string, current: boolean): string {
    return [start, current ? 'Present' : end].filter(Boolean).join(' – ');
  }
  readonly photo = input<string | null>(null); // The caller chooses the authorized private or published asset route.
  readonly document = input.required<CvDocument>(); // Omitting the document is a template error.
}
