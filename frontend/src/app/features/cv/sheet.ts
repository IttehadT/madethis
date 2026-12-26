/*
 * This component is a pure, read-only view of one CV.
 * It receives a typed value and has no account or network dependencies.
 * It can be reused for the private preview and browser printing.
 * Future public rendering must supply only an approved, filtered snapshot.
 * Angular escapes each text interpolation. No form content becomes HTML.
 * The section order comes from the document, independent of the web layout.
 */
import { Component, input } from '@angular/core';
import { CvDocument } from './document';

@Component({ selector: 'app-cv-sheet', templateUrl: './sheet.html', styleUrl: './sheet.scss' })
export class CvSheet {
  readonly document = input.required<CvDocument>(); // Omitting the document is a template error.
}
