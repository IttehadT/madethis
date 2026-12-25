/*
 * The preview form converts one proposed name into two example addresses.
 * The parent passes the active domain as an input.
 * Editing a FormControl changes only the current draft.
 * A valid submission saves one normalized value into a signal.
 * Both computed signals depend on that value, so they always agree.
 * An invalid submission keeps the previous examples visible.
 * The browser sends no handle to a server and creates no account.
 */
// Signals hold values. computed derives a value from other signals.
import { Component, computed, input, signal } from '@angular/core';
// Reactive forms connect an HTML input to validation rules.
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';

/** A local illustration only. Future claims must pass server validation and a unique database index. */
@Component({
  // Attach Angular's component metadata.
  selector: 'app-address-preview', // The parent uses this element name.
  imports: [ReactiveFormsModule], // Enables the formControl binding.
  templateUrl: './address-preview.html', // This file supplies the visible form.
  styleUrl: './address-preview.scss', // These styles belong to the preview only.
})
export class AddressPreview {
  // Expose the component to its parent and tests.
  readonly domain = input.required<string>(); // Angular requires the parent to supply a string domain.

  // This control only checks the shape needed to display an example. Never send keystrokes.
  protected readonly name = new FormControl('', {
    // Begin with an empty editable value.
    nonNullable: true, // Reset should return a string instead of null.
    validators: [
      // Run both checks whenever the value changes.
      Validators.required, // An empty name cannot produce an address.
      // Exclude xn--. Require alphanumeric ends and 1–30 interior characters.
      Validators.pattern(/^(?!xn--)[a-z0-9][a-z0-9-]{1,30}[a-z0-9]$/i),
    ],
  });
  // Keep committed examples separate from the input so typing cannot erase a valid result.
  protected readonly preview = signal('samira'); // Show a sample until the first valid submission.
  protected readonly website = computed(() => this.preview() + '.' + this.domain()); // Reading both signals tracks their changes.
  protected readonly email = computed(() => this.preview() + '@' + this.domain()); // Use the identical name with an @ separator.
  protected readonly submitted = signal(false); // Announce when the sample becomes the visitor's preview.

  /** Commit both preview values together. An invalid edit leaves the last good example visible. */
  protected showPreview(event: Event): void {
    // Angular passes the native submit event to this method.
    // A standalone FormControl has no FormGroup directive to intercept native navigation.
    event.preventDefault(); // Keep the current page and form state.
    this.name.setValue(this.name.value.trim().toLowerCase()); // Trim outer spaces and lowercase before checking validity.
    this.name.markAsTouched(); // Allow the template to display validation feedback.
    if (this.name.valid) {
      // Only publish valid examples.
      this.preview.set(this.name.value); // One write updates both derived values.
      this.submitted.set(true); // Change the screen reader label to Preview.
    }
  }
}
