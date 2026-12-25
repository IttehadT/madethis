import { Component, computed, input, signal } from '@angular/core';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';

/** A local illustration only. Future claims must pass server validation and a unique database index. */
@Component({
  selector: 'app-address-preview',
  imports: [ReactiveFormsModule],
  templateUrl: './address-preview.html',
  styleUrl: './address-preview.scss',
})
export class AddressPreview {
  readonly domain = input.required<string>();

  // This control only checks the shape needed to display an example. Never send keystrokes.
  protected readonly name = new FormControl('', {
    nonNullable: true,
    validators: [
      Validators.required,
      Validators.pattern(/^(?!xn--)[a-z0-9][a-z0-9-]{1,30}[a-z0-9]$/i),
    ],
  });
  protected readonly preview = signal('samira');
  protected readonly website = computed(() => this.preview() + '.' + this.domain());
  protected readonly email = computed(() => this.preview() + '@' + this.domain());
  protected readonly submitted = signal(false);

  /** Commit both preview values together. An invalid edit leaves the last good example visible. */
  protected showPreview(event: Event): void {
    // A standalone FormControl has no FormGroup directive to intercept native navigation.
    event.preventDefault();
    this.name.setValue(this.name.value.trim().toLowerCase());
    this.name.markAsTouched();
    if (this.name.valid) {
      this.preview.set(this.name.value);
      this.submitted.set(true);
    }
  }
}
