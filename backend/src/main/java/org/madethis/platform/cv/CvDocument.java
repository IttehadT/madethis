/*
 * This record describes the private version-one CV. It contains no account identifier.
 * Jackson calls the compact constructors below when converting JSON into Java values.
 * Optional text becomes an empty string. Missing groups become empty immutable lists.
 * This lets the user start with a single project and complete the rest another day.
 * Java validates every entry, even when the browser already checked the form.
 * A typed collection such as List<Project> can only hold that kind of entry.
 * Public fields describe a future choice. Saving never creates a public page.
 */
package org.madethis.platform.cv;

import java.net.URI; // Parse a link locally. Validation never downloads the destination.
import java.util.List; // Ordered arrays become lists in the same order.
import java.util.Set; // A set provides membership checks without duplicate values.
import java.util.UUID; // An asset reference is an opaque identifier, never a file path.

/** One complete, editable document, independent of login and website ownership. */
public record CvDocument(int schemaVersion, Personal personal, List<Education> education,
        List<Experience> experience, List<Project> projects, List<Skill> skills,
        List<Additional> additional, Settings settings) {
    static final List<String> SECTIONS = List.of("experience","education","projects","skills","additional");
    private static final Set<String> CONTACTS = Set.of("personal.fullName","personal.headline","personal.summary",
            "personal.location","personal.email","personal.phone","personal.links","personal.photoId");

    // The compact constructor runs before Java assigns these values to the final record fields.
    public CvDocument {
        require(schemaVersion == 1); // A later schema must get an explicit conversion.
        if (personal == null) personal = new Personal(null,null,null,null,null,null,null,null);
        if (settings == null) settings = new Settings(null,null,null,null,false);
        education = bounded(education,25);
        experience = bounded(experience,25);
        projects = bounded(projects,25);
        skills = bounded(skills,25);
        additional = bounded(additional,25);
    }

    /** Revision zero uses exactly the defaults applied to a first partial save. */
    public static CvDocument empty() {
        return new CvDocument(1,null,null,null,null,null,null,null);
    }

    /** A contact address here is independent of both the sign-in address and the mailbox. */
    public record Personal(String fullName, String headline, String summary, String location,
                           String email, String phone, List<Link> links, UUID photoId) {
        public Personal {
            fullName = text(fullName,120);
            headline = text(headline,160);
            summary = text(summary,1500);
            location = text(location,120);
            email = text(email,254);
            phone = text(phone,40);
            links = bounded(links,10);
            // The private editor accepts blanks and requires a complete address when present.
            require(email.isEmpty() || email.matches("[^\\s@<>]+@[^\\s@<>]+\\.[^\\s@<>]+"));
            require(phone.isEmpty() || phone.matches("[+0-9 ().-]+"));
        }
    }

    /** The renderer will supply a safe anchor and label. Submitted HTML is never interpreted. */
    public record Link(String label, String url) {
        public Link { label = text(label,120); url = https(url); }
    }

    /** Store month precision so a reader in another time zone sees the same dates. */
    public record Education(String institution, String degree, String location, String start, String end,
                            boolean current, String grade, String details) {
        public Education {
            institution = text(institution,120);
            degree = text(degree,160);
            location = text(location,120);
            grade = text(grade,80);
            details = text(details,1500);
            start = month(start); end = month(end);
            range(start,end,current);
        }
    }

    /** A position may have both a short description and individually ordered achievements. */
    public record Experience(String employer, String title, String location, String start, String end,
                             boolean current, String description, List<String> bullets) {
        public Experience {
            employer = text(employer,120);
            title = text(title,160);
            location = text(location,120);
            description = text(description,1500);
            start = month(start); end = month(end);
            range(start,end,current);
            // map changes each value independently. toList preserves the user's order.
            bullets = bounded(bullets,10).stream().map(value -> text(value,300)).toList();
        }
    }

    /** A project can link to a working demo and its source independently. */
    public record Project(String name, String role, String technologies, String description,
                          String url, String source, String date) {
        public Project {
            name = text(name,120);
            role = text(role,160);
            technologies = text(technologies,300);
            description = text(description,1500);
            url = https(url); source = https(source);
            date = month(date);
        }
    }

    /** A category may describe programming tools, spoken languages or another group of skills. */
    public record Skill(String category, String items) {
        public Skill { category = text(category,120); items = text(items,500); }
    }

    /** A structured extra entry avoids accepting arbitrary markup or layout commands. */
    public record Additional(String title, String organization, String date, String details, String url) {
        public Additional {
            title = text(title,120);
            organization = text(organization,120);
            date = month(date);
            details = text(details,1500);
            url = https(url);
        }
    }

    /** One ordered catalogue for validation and for clients discovering the allowed choices. */
    public record Theme(String id, String description) {}
    public static final List<Theme> THEMES = List.of(
            new Theme("classic","Black ink and ruled headings in a single column."),
            new Theme("modern","Teal accents with clean sans-serif headings."),
            new Theme("editorial","Large serif headings on warm white paper."),
            new Theme("compact","Tighter spacing for longer single-column CVs."));

    /** Section order must contain every supported section once. Sharing starts empty. */
    public record Settings(String theme, String pageSize, List<String> order, List<String> publicFields, boolean indexable) {
        public Settings {
            if (theme == null) theme = "classic";
            if (pageSize == null) pageSize = "A4";
            // A record constructor may replace a missing value, so capture the final choice for the lambda.
            String selected = theme;
            require(THEMES.stream().anyMatch(choice -> choice.id().equals(selected)));
            require(Set.of("A4","Letter").contains(pageSize));
            order = order == null ? SECTIONS : bounded(order,SECTIONS.size());
            require(order.containsAll(SECTIONS)); // Combined with the size limit, duplicates are impossible.
            publicFields = bounded(publicFields,SECTIONS.size() + CONTACTS.size());
            require(Set.copyOf(publicFields).size() == publicFields.size());
            for (String key : publicFields) require(SECTIONS.contains(key) || CONTACTS.contains(key));
        }
    }

    // <T> means this helper preserves the element type for every different list.
    private static <T> List<T> bounded(List<T> values, int max) {
        if (values == null) return List.of();
        require(values.size() <= max && values.stream().noneMatch(java.util.Objects::isNull));
        return List.copyOf(values); // Later edits cannot bypass validation by changing the original list.
    }

    private static String text(String value, int max) {
        if (value == null) return "";
        // Match the browser's UTF-16 length. Reject invalid surrogates and PostgreSQL's unsupported NUL.
        require(value.length() <= max && value.codePoints().noneMatch(c ->
                (c >= 0xd800 && c <= 0xdfff) || (Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t')));
        return value;
    }

    private static String month(String value) {
        String result = text(value,7);
        require(result.isEmpty() || result.matches("[1-9][0-9]{3}-(0[1-9]|1[0-2])"));
        return result;
    }

    private static void range(String start, String end, boolean current) {
        require(!current || end.isEmpty()); // A current role cannot already have ended.
        require(start.isEmpty() || end.isEmpty() || start.compareTo(end) <= 0); // Fixed-width months sort chronologically.
    }

    private static String https(String value) {
        String result = text(value,2048);
        if (result.isEmpty()) return result;
        URI link = URI.create(result); // A malformed URI throws and rejects the entire write.
        require("https".equalsIgnoreCase(link.getScheme()) && link.getHost() != null
                && link.getUserInfo() == null && link.getPort() <= 65535);
        return result;
    }

    static void require(boolean condition) {
        if (!condition) throw new IllegalArgumentException("Invalid CV"); // Never reflect private content in an error.
    }
}
