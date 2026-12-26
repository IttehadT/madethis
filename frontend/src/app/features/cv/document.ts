/*
 * The editor, printer and future public view share these version-one fields.
 * A page of the form maps to a named property of the private document.
 * Lists preserve the owner's chosen order. No database or account ID is editable.
 * Missing groups are filled by Spring before the first response reaches Angular.
 * A theme changes appearance independently of the application's light or dark mode.
 * The revision outside the document prevents two writers from overwriting each other.
 * These types help the compiler. The server still validates every submitted value.
 */
/** These keys are also the only names allowed in the section order. */
export const sections = ['experience', 'education', 'projects', 'skills', 'additional'] as const;
export type Section = (typeof sections)[number]; // Indexed access forms a union of the five string literals.
/** A literal tuple drives both the picker and TypeScript's set of allowed strings. */
export const themes = ['classic', 'modern', 'editorial', 'compact'] as const;
export type Theme = (typeof themes)[number];

/** A start or end month uses YYYY-MM. An empty end may mean an ongoing role. */
interface Period {
  location: string;
  start: string;
  end: string;
  current: boolean;
}

/** Each array has its own item shape. This matches CvDocument in the Java service. */
export interface CvDocument {
  schemaVersion: 1;
  personal: {
    fullName: string;
    headline: string;
    summary: string;
    location: string;
    email: string;
    phone: string;
    links: { label: string; url: string }[];
    photoId: string | null;
  };
  education: (Period & { institution: string; degree: string; grade: string; details: string })[];
  experience: (Period & {
    employer: string;
    title: string;
    description: string;
    bullets: string[];
  })[];
  projects: {
    name: string;
    role: string;
    technologies: string;
    description: string;
    url: string;
    source: string;
    date: string;
  }[];
  skills: { category: string; items: string }[];
  additional: { title: string; organization: string; date: string; details: string; url: string }[];
  settings: {
    theme: Theme;
    pageSize: 'A4' | 'Letter';
    order: Section[];
    publicFields: string[]; // These preferences do not make content public.
    indexable: boolean;
  };
}

/** The server increments revision only after committing the matching document. */
export interface Draft {
  document: CvDocument;
  revision: number;
}
/** Only private editor callers construct this route. The shared sheet accepts a URL supplied by its host. */
export function privatePhoto(cv: CvDocument): string | null {
  return cv.personal.photoId ? '/api/v1/me/media/' + encodeURIComponent(cv.personal.photoId) : null;
}
