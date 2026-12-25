/*
 * ESLint reads this file when npm runs lint.
 * The first rule group covers TypeScript code and tests.
 * The second group reads Angular template markup.
 * Accessibility rules catch issues such as unlabeled controls.
 * The exported configuration combines the recommended rule collections.
 */
// TypeScript rules check component logic. Angular's template rules also catch
// missing labels and inaccessible click targets before a browser test runs.
const js = require('@eslint/js'); // Load general JavaScript rules.
const ts = require('typescript-eslint'); // Add TypeScript syntax and rules.
const angular = require('angular-eslint'); // Add Angular-specific checks.
const { defineConfig } = require('eslint/config'); // Destructure the configuration helper.

module.exports = defineConfig( // CommonJS exports this value to ESLint.
  {
    files: ['**/*.ts'], // Match TypeScript in nested directories.
    extends: [js.configs.recommended, ...ts.configs.recommended, ...angular.configs.tsRecommended], // Spread combines lists of rules.
  },
  {
    files: ['src/**/*.html'], // Check application markup.
    // Apply template and accessibility rules.
    extends: [...angular.configs.templateRecommended, ...angular.configs.templateAccessibility],
  },
);
