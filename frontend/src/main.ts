/*
 * The browser starts running our Angular code here.
 * index.html provides an empty app-root element.
 * App describes what should appear inside it.
 * appConfig tells Angular which shared services to prepare.
 * A failed start reports a short message without dumping the error object.
 */
// Bootstrap the standalone root. Never log a response body or installation details.
import { bootstrapApplication } from '@angular/platform-browser'; // Load Angular's startup function.
import { appConfig } from './app/app.config'; // Use this workspace's providers.
import { App } from './app/app'; // Import the root component class.
import { captureLink } from './app/features/account/account-api'; // Read a one-use proof before routing.

captureLink(); // Replace the private fragment with the clean form path before any network call.
bootstrapApplication(App, appConfig).catch(() => console.error('Application startup failed.')); // A rejected promise calls catch.
