/*
 * Compare the last acknowledged document, the unsaved local values and a fresh GET.
 * Separate personal fields merge independently. An ordered collection stays together.
 * A list has no stable per-entry identifier, so matching entries by index would lose data.
 * Automatic choices cover only one-sided edits. A tie requires an explicit choice.
 * The parent pauses writes and keeps both snapshots in memory until the owner decides.
 * Output carries just the chosen document. The parent owns the revision and transport.
 */
import { Component, computed, input, output, signal } from '@angular/core';
import { CvDocument, Draft, sections, privatePhoto } from './document';
import { CvSheet } from './sheet';

interface Difference {
  name: string;
  initial: 'local' | 'saved' | null;
  apply: (result: CvDocument) => void;
}

/** JSON content equality independent of the order in which the form constructed object keys. */
function equal(a: unknown, b: unknown): boolean {
  if (a === b) return true;
  if (!a || !b || typeof a !== 'object' || typeof b !== 'object') return false;
  if (Array.isArray(a) !== Array.isArray(b)) return false;
  const entries = Object.entries(a);
  return (
    entries.length === Object.keys(b).length &&
    entries.every(([key, value]) => Object.hasOwn(b, key) && equal(value, Reflect.get(b, key)))
  );
}

@Component({
  selector: 'app-cv-compare',
  imports: [CvSheet],
  templateUrl: './compare.html',
  styleUrl: './compare.scss',
})
export class Compare {
  readonly privatePhoto = privatePhoto;
  readonly base = input.required<CvDocument>();
  readonly local = input.required<CvDocument>();
  readonly latest = input.required<Draft>();
  readonly resolved = output<CvDocument>();
  private readonly choices = signal<Record<string, 'local' | 'saved'>>({});

  // Start from the saved copy. Each difference carries a typed way to apply its local value.
  readonly differences = computed(() => {
    const base = this.base(),
      local = this.local(),
      saved = this.latest().document;
    const rows: Difference[] = [];
    const compare = (
      name: string,
      before: unknown,
      mine: unknown,
      theirs: unknown,
      apply: Difference['apply'],
    ) => {
      if (equal(mine, theirs)) return;
      const initial = equal(before, mine) ? 'saved' : equal(before, theirs) ? 'local' : null;
      rows.push({ name, initial, apply });
    };
    const personal = <K extends keyof CvDocument['personal']>(key: K) => {
      compare(key, base.personal[key], local.personal[key], saved.personal[key], (result) => {
        result.personal[key] = local.personal[key];
      });
    };
    for (const field of [
      'fullName',
      'headline',
      'summary',
      'email',
      'phone',
      'location',
      'links',
      'photoId',
    ] as const)
      personal(field);
    const section = <K extends keyof CvDocument>(key: K) => {
      compare(key, base[key], local[key], saved[key], (result) => {
        result[key] = local[key];
      });
    };
    for (const key of sections) section(key);
    section('settings');
    return rows;
  });
  readonly ready = computed(() => this.differences().every((row) => !!this.choice(row)));

  choice(row: Difference): 'local' | 'saved' | null {
    return this.choices()[row.name] ?? row.initial;
  }
  choose(name: string, value: 'local' | 'saved'): void {
    this.choices.update((previous) => ({ ...previous, [name]: value }));
  }
  /** Preserve both source snapshots until all decisions have been made. */
  merge(): void {
    if (!this.ready()) return;
    const result = structuredClone(this.latest().document);
    for (const row of this.differences()) if (this.choice(row) === 'local') row.apply(result);
    this.resolved.emit(result);
  }
}
