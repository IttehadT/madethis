/*
 * The editor uses a typed FormArray for each repeatable list in the document.
 * Each array holds groups of related fields. An experience also has a bullet array.
 * Each constructor below copies one saved row or supplies an empty new one.
 * Moving the control preserves its validation and focus instead of rewriting text.
 * Keep the editor labels and length limits next to the factories they describe.
 * The server repeats all checks because browser validation can be bypassed.
 */
import { AbstractControl, FormArray, FormBuilder, Validators } from '@angular/forms';
import { CvDocument, Section } from './document';

const fb = new FormBuilder().nonNullable;
type Collection = Section | 'links';
type Field = [key: string, label: string, max: number];
const place: Field = ['location', 'Location', 120];
const details: Field = ['details', 'Details', 1500];
const url: Field = ['url', 'Link', 2048];
const month: Field = ['date', 'Month', 7];
const period: Field[] = [place, ['start', 'Start month', 7], ['end', 'End month', 7]];

/** Keep list headings identical between the editor and paper. */
export const titles: Record<Collection, string> = {
  links: 'Links',
  experience: 'Experience',
  education: 'Education',
  projects: 'Projects',
  skills: 'Skills',
  additional: 'Additional',
};

/** The template uses month, URL, multi-line or single-line controls according to the field. */
export const fields: Record<Collection, Field[]> = {
  links: [['label', 'Label', 120], url],
  experience: [
    ['title', 'Job title', 160],
    ['employer', 'Employer', 120],
    ...period,
    ['description', 'Description', 1500],
  ],
  education: [
    ['institution', 'Institution', 120],
    ['degree', 'Degree or program', 160],
    ...period,
    ['grade', 'Grade', 80],
    details,
  ],
  projects: [
    ['name', 'Project name', 120],
    ['role', 'Role', 160],
    ['technologies', 'Technologies', 300],
    ['description', 'Description', 1500],
    month,
    url,
    ['source', 'Source link', 2048],
  ],
  skills: [
    ['category', 'Category', 120],
    ['items', 'Skills or languages', 500],
  ],
  additional: [['title', 'Title', 120], ['organization', 'Organization', 120], month, details, url],
};

/** Never bind an unvalidated component of an incomplete URL to a preview link. */
export function safeLink(value: string): boolean {
  try {
    const link = new URL(value);
    return (
      /^https:\/\/[^\s\\]+$/i.test(value) && !link.username && !link.password && !!link.hostname
    );
  } catch {
    return false;
  }
}
function link(value = '') {
  return fb.control(value, (c) => (!c.value || safeLink(c.value) ? null : { https: true }));
}
// YYYY-MM has a natural lexical order. A missing month is allowed on an unfinished CV.
function dates(group: AbstractControl) {
  const start = group.get('start')?.value,
    end = group.get('end')?.value;
  return end && (group.get('current')?.value || (start && start > end)) ? { period: true } : null;
}
function months(row?: CvDocument['experience'][number] | CvDocument['education'][number]) {
  return {
    location: row?.location ?? '',
    start: row?.start ?? '',
    end: row?.end ?? '',
    current: row?.current ?? false,
  };
}
const create = {
  links: (v?: CvDocument['personal']['links'][number]) =>
    fb.group({ label: v?.label ?? '', url: link(v?.url) }),
  experience: (v?: CvDocument['experience'][number]) =>
    fb.group(
      {
        ...months(v),
        employer: v?.employer ?? '',
        title: v?.title ?? '',
        description: v?.description ?? '',
        bullets: fb.array((v?.bullets ?? []).map((b) => fb.control(b, Validators.maxLength(300)))),
      },
      { validators: dates },
    ),
  education: (v?: CvDocument['education'][number]) =>
    fb.group(
      {
        ...months(v),
        institution: v?.institution ?? '',
        degree: v?.degree ?? '',
        grade: v?.grade ?? '',
        details: v?.details ?? '',
      },
      { validators: dates },
    ),
  projects: (v?: CvDocument['projects'][number]) =>
    fb.group({
      name: v?.name ?? '',
      date: v?.date ?? '',
      role: v?.role ?? '',
      technologies: v?.technologies ?? '',
      description: v?.description ?? '',
      url: link(v?.url),
      source: link(v?.source),
    }),
  skills: (v?: CvDocument['skills'][number]) =>
    fb.group({ category: v?.category ?? '', items: v?.items ?? '' }),
  additional: (v?: CvDocument['additional'][number]) =>
    fb.group({
      title: v?.title ?? '',
      organization: v?.organization ?? '',
      date: v?.date ?? '',
      details: v?.details ?? '',
      url: link(v?.url),
    }),
};

/** One stable parent lets the editor subscribe once across draft reloads. */
export class Entries {
  readonly fields = fields;
  readonly titles = titles;
  readonly form = fb.group({
    links: new FormArray<ReturnType<typeof create.links>>([]),
    education: new FormArray<ReturnType<typeof create.education>>([]),
    experience: new FormArray<ReturnType<typeof create.experience>>([]),
    projects: new FormArray<ReturnType<typeof create.projects>>([]),
    skills: new FormArray<ReturnType<typeof create.skills>>([]),
    additional: new FormArray<ReturnType<typeof create.additional>>([]),
  });
  readonly lists = this.form.controls;

  /** Hydrate the six independent arrays without triggering any autosave. */
  load(cv: CvDocument): void {
    const quiet = { emitEvent: false };
    for (const list of Object.values(this.lists)) list.clear(quiet);
    this.lists.links.push(cv.personal.links.map(create.links), quiet);
    this.lists.education.push(cv.education.map(create.education), quiet);
    this.lists.experience.push(cv.experience.map(create.experience), quiet);
    this.lists.projects.push(cv.projects.map(create.projects), quiet);
    this.lists.skills.push(cv.skills.map(create.skills), quiet);
    this.lists.additional.push(cv.additional.map(create.additional), quiet);
  }

  /** Bind each factory to its exact group type before a dynamic template selects the operation. */
  private bind<T extends AbstractControl>(list: FormArray<T>, create: () => T, max = 25) {
    return {
      add: () => {
        if (list.length < max) list.push(create());
      },
      move: (index: number, delta: number) => this.move(list, index, delta),
    };
  }
  readonly actions = {
    links: this.bind(this.lists.links, create.links, 10),
    education: this.bind(this.lists.education, create.education),
    experience: this.bind(this.lists.experience, create.experience),
    projects: this.bind(this.lists.projects, create.projects),
    skills: this.bind(this.lists.skills, create.skills),
    additional: this.bind(this.lists.additional, create.additional),
  };
  invalid(row: AbstractControl, field: string): boolean {
    return row.get(field)?.invalid ?? false;
  }
  bullet(index: number): void {
    const list = this.lists.experience.at(index).controls.bullets;
    if (list.length < 10) list.push(fb.control('', Validators.maxLength(300)));
  }
  /** Suppress the temporary removal event. A reorder is one edit, never a deletion followed by an edit. */
  move<T extends AbstractControl>(list: FormArray<T>, index: number, delta: number): void {
    const to = index + delta;
    if (to < 0 || to >= list.length) return;
    // Angular's conditional at() return type loses T inside this generic function.
    // The same typed array supplies and receives the control. No JSON is asserted here.
    const item = list.at(index) as T;
    list.removeAt(index, { emitEvent: false });
    list.insert(to, item);
  }
}
