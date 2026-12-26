/*
 * This Angular entry renders one already filtered CV for a single HTTP request.
 * New injection state prevents visitors from sharing the previous page's data.
 * Metadata is assigned through DOM methods so owner text cannot become markup.
 * The shared CV component renders only typed fields and approved HTTPS links.
 * No application bootstrap script, hydration state or login form is sent.
 * The public URL and report destination are derived by the trusted Node server.
 * Only the Nginx wildcard route can reach that internal process.
 */
import '@angular/compiler';
import { Component, DOCUMENT, enableProdMode, inject, InjectionToken } from '@angular/core';
import { bootstrapApplication, Title } from '@angular/platform-browser';
import { provideServerRendering, renderApplication } from '@angular/platform-server';
import { CvSheet } from '../src/app/features/cv/sheet';
import type { CvDocument } from '../src/app/features/cv/document';

enableProdMode(); // Do not emit development debugging metadata into public HTML.
interface Page {
  document: CvDocument | null;
  photo: string | null;
  canonical: string;
  report: string;
}
const CONTENT = new InjectionToken<Page>('Public copy');

@Component({
  selector: 'app-hosted',
  imports: [CvSheet],
  template: `
    <main>
      @if (page.document; as doc) {
        <app-cv-sheet [document]="doc" [photo]="page.photo" />
      } @else {
        <h1>This site has not been published yet.</h1>
      }
    </main>
    <footer><a [href]="page.report" rel="noreferrer">Report this website</a></footer>
  `,
})
class Hosted {
  readonly page = inject(CONTENT);
  constructor() {
    const dom = inject(DOCUMENT);
    const cv = this.page.document;
    inject(Title).setTitle(
      cv
        ? [cv.personal.fullName, cv.personal.headline].filter(Boolean).join(' · ')
        : 'Website status',
    );
    const canonical = dom.createElement('link');
    canonical.setAttribute('rel', 'canonical');
    canonical.setAttribute('href', this.page.canonical);
    dom.head.appendChild(canonical);
    const robots = dom.createElement('meta');
    robots.setAttribute('name', 'robots');
    robots.setAttribute('content', cv?.settings.indexable ? 'index, follow' : 'noindex, nofollow');
    dom.head.appendChild(robots);
  }
}

/** Render a fresh tree with the current request's context, no global mutable document. */
export function render(page: Page, document: string): Promise<string> {
  return renderApplication(
    (context) =>
      bootstrapApplication(
        Hosted,
        { providers: [provideServerRendering(), { provide: CONTENT, useValue: page }] },
        context,
      ),
    // Node constructs this URL from the validated label and configured domain, never the request URL.
    { document, url: page.canonical, allowedHosts: [new URL(page.canonical).host] },
  );
}
