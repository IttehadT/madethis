import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { App, PublicIdentity } from './app';

const site: PublicIdentity = {
  authorName: 'Test Author',
  authorUrl: 'https://github.com/test',
  repositoryUrl: 'https://github.com/test/example',
  brandName: 'Example',
  logoUrl: null,
  baseDomain: 'profiles.test',
  colorMode: 'dark',
  glassMode: 'solid',
};

/** Replace only HTTP transport. Exercise real Angular templates, validation and change detection. */
describe('Installation and preview', () => {
  function render() {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    const http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(App);
    const root: HTMLElement = fixture.nativeElement;
    fixture.detectChanges();
    return { http, fixture, root };
  }

  afterEach(() => TestBed.inject(HttpTestingController).verify());

  it('shows loading, retries an unavailable API and never invents a default domain', () => {
    const { http, fixture, root } = render();
    expect(root.textContent).toContain('Loading site settings');
    http.expectOne('/api/v1/config').flush(null, { status: 503, statusText: 'Unavailable' });
    fixture.detectChanges();
    expect(root.querySelector('[role="alert"]')).toBeTruthy();
    expect(root.querySelector('form')).toBeNull();
    root.querySelector('button')?.click();
    http.expectOne('/api/v1/config').flush(site);
    fixture.detectChanges();
    expect(root.textContent).toContain(site.brandName);
    expect(root.textContent).toContain(site.authorName);
    expect(root.querySelector('.site')?.getAttribute('data-glass')).toBe('solid');
    expect(root.querySelector('.site')?.getAttribute('data-color')).toBe('dark');
    expect(root.querySelector('.brand img')).toBeNull();
  });

  it('uses a supplied logo and builds both addresses without an additional request', () => {
    const { http, fixture, root } = render();
    http.expectOne('/api/v1/config').flush({ ...site, logoUrl: '/api/v1/brand-logo' });
    fixture.detectChanges();
    expect(root.querySelector('img')?.alt).toBe(site.brandName);
    const input = root.querySelector('input')!;
    const submit = (value: string): void => {
      input.value = value;
      input.dispatchEvent(new Event('input'));
      root.querySelector('form')?.dispatchEvent(new Event('submit'));
      fixture.detectChanges();
    };
    submit('  Ann-Lee  ');
    expect(root.textContent).toContain('ann-lee.profiles.test');
    expect(root.textContent).toContain('ann-lee@profiles.test');
    for (const invalid of ['', 'ab', '-bad', 'a.b', 'xn--demo', 'a'.repeat(33)]) {
      submit(invalid);
      expect(input.getAttribute('aria-invalid')).toBe('true');
      expect(root.textContent).toContain('ann-lee.profiles.test');
    }
  });
});
