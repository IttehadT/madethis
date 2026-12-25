/*
 * These tests render the real application component in a simulated DOM.
 * TestBed supplies dependencies and a fake HTTP transport.
 * flush supplies a reply immediately, without contacting the real server.
 * detectChanges updates HTML after the test changes state.
 * The first example covers loading, failure, retry and text branding.
 * The second checks a supplied logo and successful and invalid form entries.
 * Any additional unmatched request fails the test at cleanup.
 */
import { provideHttpClient } from '@angular/common/http'; // Start with the normal HTTP providers.
// Replace their transport with a test backend.
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing'; // Create an isolated Angular test environment.
import { App, PublicIdentity } from './app'; // Use the real component and its response shape.

const site: PublicIdentity = {
  // A typed fixture supplies synthetic public data.
  authorName: 'Test Author', // Footer label for the assertion below.
  authorUrl: 'https://github.com/test', // Synthetic profile URL.
  repositoryUrl: 'https://github.com/test/example', // Synthetic source URL.
  brandName: 'Example', // Check both logo fallback and accessible image text.
  logoUrl: null, // Start in text-only mode.
  baseDomain: 'profiles.test', // A test-only address suffix.
  colorMode: 'dark', // Select the dark surface explicitly.
  glassMode: 'solid', // Request opaque controls.
};

/** Replace only HTTP transport. Exercise real Angular templates, validation and change detection. */
describe('Installation and preview', () => {
  // Group related examples.
  function render() {
    // Each invocation builds a fresh component.
    TestBed.configureTestingModule({
      // Set up dependency injection for this test.
      providers: [provideHttpClient(), provideHttpClientTesting()], // Order matters. The testing transport overrides the real one.
    });
    const http = TestBed.inject(HttpTestingController); // This controller can inspect and answer HTTP calls.
    const fixture = TestBed.createComponent(App); // Create the root component and start the initial GET.
    const root: HTMLElement = fixture.nativeElement; // Read the native root for assertions.
    fixture.detectChanges(); // Display the initial loading state.
    return { http, fixture, root }; // Expose the three test handles by name.
  }

  afterEach(() => TestBed.inject(HttpTestingController).verify()); // Reject leftover HTTP calls after each case.

  it('shows loading, retries an unavailable API and never invents a default domain', () => {
    // First exercise recovery.
    const { http, fixture, root } = render(); // Destructure the returned object by property name.
    expect(root.textContent).toContain('Loading site settings'); // Check the message before providing data.
    http.expectOne('/api/v1/config').flush(null, { status: 503, statusText: 'Unavailable' }); // Simulate an unavailable service.
    fixture.detectChanges(); // Render the failure branch.
    expect(root.querySelector('[role="alert"]')).toBeTruthy(); // Assistive technology should learn about the failure.
    expect(root.querySelector('form')).toBeNull(); // Hide the preview without a trusted domain.
    root.querySelector('button')?.click(); // Optional chaining clicks an existing retry button.
    http.expectOne('/api/v1/config').flush(site); // The second request receives valid settings.
    fixture.detectChanges(); // Render the configured view.
    expect(root.textContent).toContain(site.brandName); // Check brand text.
    expect(root.textContent).toContain(site.authorName); // Check attribution.
    expect(root.querySelector('.site')?.getAttribute('data-glass')).toBe('solid'); // Check transparency selection.
    expect(root.querySelector('.site')?.getAttribute('data-color')).toBe('dark'); // Check the chosen palette.
    expect(root.querySelector('.brand img')).toBeNull(); // No image should appear for null.
  });

  it('uses a supplied logo and builds both addresses without an additional request', () => {
    // Now test the input and logo path.
    const { http, fixture, root } = render(); // Reset all component state.
    // Spread the fixture and replace just the logo.
    http.expectOne('/api/v1/config').flush({ ...site, logoUrl: '/api/v1/brand-logo' });
    fixture.detectChanges(); // Wait for the image element to be rendered.
    expect(root.querySelector('img')?.alt).toBe(site.brandName); // The image needs a meaningful alternative.
    const input = root.querySelector('input')!; // The trailing ! asserts that an input exists here.
    const submit = (value: string): void => {
      // Group the DOM events used by each example.
      input.value = value; // Put the sample in the field.
      input.dispatchEvent(new Event('input')); // Tell Angular the draft changed.
      root.querySelector('form')?.dispatchEvent(new Event('submit')); // Run the submission handler.
      fixture.detectChanges(); // Make the new result visible to the test.
    };
    submit('  Ann-Lee  '); // Include outer whitespace and mixed case.
    expect(root.textContent).toContain('ann-lee.profiles.test'); // The website should be normalized.
    expect(root.textContent).toContain('ann-lee@profiles.test'); // The email should use the same value.
    // Try missing, short, malformed and oversized names.
    for (const invalid of ['', 'ab', '-bad', 'a.b', 'xn--demo', 'a'.repeat(33)]) {
      submit(invalid); // Repeat the exact same submission sequence.
      expect(input.getAttribute('aria-invalid')).toBe('true'); // Invalid input should be announced.
      expect(root.textContent).toContain('ann-lee.profiles.test'); // A failed edit preserves the prior preview.
    }
  });
});
