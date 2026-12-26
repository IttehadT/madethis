/*
 * Send the documented minimum draft through Jackson and real PostgreSQL.
 * The transaction rolls back after each test, including its synthetic owner.
 * A missing collection should round-trip as empty and each new CV starts private.
 * Exercise strict types, unsupported versions, malicious links and impossible dates.
 * A rejected write must not echo a person's input or create a row.
 * Later tests reuse this fixture for session, revision and asset checks.
 */
package org.madethis.platform.cv;

import java.util.*;
import org.madethis.platform.auth.AccountSessions.Member;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.madethis.platform.PostgresIntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.*;

@Transactional
class CvTest extends PostgresIntegrationTest {
    @Autowired JdbcTemplate db; // Spring provides the same data source used by the app.

    @Autowired MockMvc mvc;
    @Autowired CvService service;
    private final String path = "/api/v1/me/cv", host = "127.0.0.1:4200";

    // Test the real session boundary using an active grant tied to this synthetic account.
    private Member member() {
        UUID id = user(), grant = UUID.randomUUID();
        db.update("INSERT INTO platform.access_grants(id,user_id,kind,method) VALUES (?,?,'BROWSER','password')",grant,id);
        return new Member(id,grant);
    }

    private MockHttpServletRequestBuilder browser(MockHttpServletRequestBuilder request, Member actor) {
        return request.header("Host",host).header("Origin","http://"+host)
                .with(authentication(UsernamePasswordAuthenticationToken.authenticated(actor,null,List.of())))
                .with(r->{ r.setRemoteAddr("192.0.2.97"); return r; });
    }

    private MockHttpServletRequestBuilder save(Member actor,long revision,String fields) {
        return browser(put(path),actor).contentType("application/json").content(payload(revision,fields))
                .session(new org.springframework.mock.web.MockHttpSession()).with(csrf().asHeader());
    }

    @Autowired PublicationService publications;

    // Only a verified owner with a hosted website can approve the current revision.
    @Test void publishingFreezesARevisionAndWithdrawsOnExternalSwitch() {
        var actor=member();
        UUID owner=actor.owner();
        db.update("INSERT INTO platform.handles(handle,user_id) VALUES ('public-example',?)",owner);
        var key=publications.review(actor).target().key();
        var approve=new PublicationService.Decision(key,1L,true);
        service.save(owner,payload(0,"""
            ,"personal":{"fullName":"Alex","summary":"First","email":"secret@example.test"},
             "settings":{"publicFields":["personal.fullName","personal.summary"]}
            """));
        assertThatThrownBy(()->publications.decide(actor,new PublicationService.Decision(key,0L,true),true))
                .hasMessage("VERSION_CONFLICT");
        assertThatThrownBy(()->publications.decide(actor,new PublicationService.Decision(key,1L,false),true))
                .hasMessage("CONFIRMATION_REQUIRED");
        assertThat(publications.decide(actor,approve,true).published()).isTrue();
        assertThatThrownBy(()->publications.decide(actor,approve,true)).hasMessage("SITE_CHANGED");
        service.save(owner,payload(1,"")); // A subsequent blank draft must leave the published copy intact.
        assertThat(db.queryForObject("SELECT snapshot::text FROM platform.publications WHERE user_id=?",String.class,owner))
                .contains("First").doesNotContain("secret@example.test");
        db.update("UPDATE platform.handles SET desired_mode='EXTERNAL' WHERE user_id=?",owner);
        assertThat(publications.review(actor).target()).isNull();
        assertThatThrownBy(()->publications.decide(actor,approve,true)).hasMessage("SITE_CHANGED");
        db.update("UPDATE platform.handles SET desired_mode='HOSTED' WHERE user_id=?",owner);
        var current=publications.review(actor).target();
        assertThat(current.published()).isFalse();
        assertThatThrownBy(()->publications.decide(actor,new PublicationService.Decision(current.key(),2L,true),true))
                .hasMessage("INCOMPLETE_CV");
    }

    @Test void hostedReadsUseOnlyCurrentConsentAndPinnedPhoto() throws Exception {
        var actor=member();
        UUID owner=actor.owner();
        String hostName="artist.profiles.test:8080",internal="/internal/public-cv";
        db.update("INSERT INTO platform.handles(handle,user_id) VALUES ('artist',?)",owner);
        var photo=service.upload(owner,png(20),"image/png");
        service.save(owner,payload(0,"""
            ,"personal":{"fullName":"Alex","summary":"Public project","location":"Hidden","photoId":"%s"},
             "settings":{"publicFields":["personal.fullName","personal.summary","personal.photoId"]}
            """.formatted(photo)));
        var key=publications.review(actor).target().key();
        var live=publications.decide(actor,new PublicationService.Decision(key,1L,true),true);
        var body=mvc.perform(get(internal).header("Host",hostName)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains("Public project").doesNotContain("Hidden",owner.toString(),photo.toString());
        var asset=publications.page("artist").photo();
        service.save(owner,payload(1,"")); // Changing the draft cannot remove a published photo.
        assertThatThrownBy(()->service.discard(owner,photo)).hasMessage("PHOTO_UNAVAILABLE");
        mvc.perform(get(asset).header("Host",hostName)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control","no-store"));
        mvc.perform(get(asset).header("Host","another.profiles.test:8080")).andExpect(status().isNotFound());
        mvc.perform(get(internal).header("Host",host)).andExpect(status().isForbidden());
        mvc.perform(get(internal).header("Host",hostName).header("Forwarded","host=bad")).andExpect(status().isForbidden());
        publications.decide(actor,new PublicationService.Decision(live.key(),null,true),false);
        mvc.perform(get(asset).header("Host",hostName)).andExpect(status().isNotFound());
        assertThat(publications.page("artist").document()).isNull();
    }

    @Test void previewIncludesOnlyExplicitChoices() throws Exception {
        var owner=member();
        var fields="""
                ,"personal":{"fullName":"Alex","phone":"1234","email":"never@example.test","summary":"Private"},
                 "projects":[{"name":"Visible"}],"skills":[{"items":"Unlisted"}]
                """;
        mvc.perform(save(owner,0,fields)).andExpect(status().isOk());
        mvc.perform(browser(get(path+"/preview"),owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.ready").value(false)).andExpect(jsonPath("$.document.personal.fullName").value(""));
        mvc.perform(save(owner,1,fields+"""
                ,"settings":{"publicFields":["personal.fullName","projects"]}
                """)).andExpect(status().isOk());
        var body=mvc.perform(browser(get(path+"/preview"),owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.ready").value(true)).andExpect(jsonPath("$.revision").value(2))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains("Alex","Visible").doesNotContain("1234","never@example.test","Unlisted","Private");
        assertThat(service.read(owner.owner()).document().personal().phone()).isEqualTo("1234");
    }

    @Test void privateSavesAreRevisionCheckedAndRequireProof() throws Exception {
        var owner=member();
        mvc.perform(browser(get(path),owner)).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(0));
        mvc.perform(browser(put(path),owner).content(payload(0,"")).contentType("application/json"))
                .andExpect(status().isForbidden());
        mvc.perform(save(owner,0,",\"personal\":{\"fullName\":\"Private\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));
        mvc.perform(save(owner,0,"")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT")).andExpect(jsonPath("$.latestRevision").value(1));
        mvc.perform(browser(get(path),member())).andExpect(jsonPath("$.document.personal.fullName").value(""));
        mvc.perform(browser(get(path),owner)).andExpect(jsonPath("$.document.personal.fullName").value("Private"));
        mvc.perform(save(owner,1,",\"unexpected\":true")).andExpect(status().isBadRequest());
        mvc.perform(save(owner,1,"").content(new byte[257025])).andExpect(status().isPayloadTooLarge());
        mvc.perform(save(owner,1,"")).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(2));
    }

    private byte[] png(int width) throws Exception {
        var image = new java.awt.image.BufferedImage(width,20,java.awt.image.BufferedImage.TYPE_INT_RGB);
        var output = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image,"png",output);
        return output.toByteArray();
    }

    @Test void photoBytesStayPrivateAndAppearInOwnerExportOnly() throws Exception {
        var owner=member();
        var other=member();
        byte[] data=png(2048);
        String media="/api/v1/me/media";
        var uploaded=mvc.perform(browser(post(media),owner).contentType("image/png").content(data)
                .session(new org.springframework.mock.web.MockHttpSession()).with(csrf().asHeader()))
                .andExpect(status().isCreated()).andReturn().getResponse();
        UUID id=UUID.fromString(new tools.jackson.databind.json.JsonMapper()
                .readTree(uploaded.getContentAsByteArray()).path("id").asString());
        String field=",\"personal\":{\"photoId\":\""+id+"\"}";
        mvc.perform(save(other,0,field)).andExpect(status().isBadRequest());
        mvc.perform(browser(get(media+"/"+id),other)).andExpect(status().isNotFound());
        mvc.perform(save(owner,0,field)).andExpect(status().isOk());
        byte[] result=mvc.perform(browser(get(media+"/"+id),owner)).andExpect(status().isOk())
                .andExpect(content().contentType("image/jpeg")).andReturn().getResponse().getContentAsByteArray();
        assertThat(javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(result)).getWidth()).isEqualTo(1024);
        String export="/api/v1/me/export";
        // An ordinary sign-in permits editing. The full account export requires fresh proof.
        mvc.perform(browser(get(export),owner)).andExpect(status().isPreconditionRequired());
        db.update("UPDATE platform.access_grants SET reauthenticated_at=now() WHERE id IN (?,?)",owner.grant(),other.grant());
        assertThat(mvc.perform(browser(get(export),owner)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .contains(Base64.getEncoder().encodeToString(result),id.toString(),"schemaVersion");
        assertThat(mvc.perform(browser(get(export),other)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .doesNotContain(id.toString());
        mvc.perform(browser(delete(media+"/"+id),owner).content(new byte[0])
                .session(new org.springframework.mock.web.MockHttpSession()).with(csrf().asHeader()))
                .andExpect(status().isConflict());
        mvc.perform(browser(delete("/api/v1/me"),owner).contentType("application/json").content("{\"confirmed\":true}")
                .session(new org.springframework.mock.web.MockHttpSession()).with(csrf().asHeader()))
                .andExpect(status().isAccepted());
        assertThat(db.queryForObject("SELECT count(*) FROM platform.media WHERE id=?",Integer.class,id)).isZero();
        assertThat(db.queryForObject("SELECT count(*) FROM platform.cvs WHERE user_id=?",Integer.class,owner.owner())).isZero();
        service.removeUnused();
        assertThat(java.nio.file.Files.exists(java.nio.file.Path.of("target/test-photos",id+".jpg"))).isFalse();
    }

    @Test void rejectsFalseTypesAndOversizedImages() throws Exception {
        byte[] wrongType=png(5),wide=png(4097);
        assertThatThrownBy(()->PhotoImage.process(wrongType,"image/jpeg")).hasMessage("INVALID_PHOTO");
        assertThatThrownBy(()->PhotoImage.process(wide,"image/png")).hasMessage("INVALID_PHOTO");
        assertThatThrownBy(()->PhotoImage.process("<svg/>".getBytes(StandardCharsets.UTF_8),"image/png")).hasMessage("INVALID_PHOTO");
        assertThatThrownBy(()->PhotoImage.process(new byte[3145729],"image/png")).hasMessage("INVALID_PHOTO");
    }

    @Test void expiredStagingCannotRemoveTheActivePhoto() throws Exception {
        // Simulate a client that uploads ten times but attaches only the first portrait.
        var owner=user();
        byte[] data=png(5);
        var selected=service.upload(owner,data,"image/png");
        service.save(owner,payload(0,",\"personal\":{\"photoId\":\""+selected+"\"}"));
        for (int i=1;i<10;i++) service.upload(owner,data,"image/png");
        assertThatThrownBy(()->service.upload(owner,data,"image/png")).hasMessage("PHOTO_LIMIT");
        // Move only the fixture's timestamps, keeping the machine clock untouched.
        db.update("UPDATE platform.media SET created_at=now()-interval '25 hours' WHERE user_id=?",owner);
        service.removeUnused();
        assertThat(service.exportPhotos(owner)).containsOnlyKeys(selected);
        service.save(owner,payload(1,"")); // Removing the reference denies reads before physical cleanup.
        assertThatThrownBy(()->service.photo(owner,selected)).hasMessage("PHOTO_NOT_FOUND");
        service.removeUnused();
    }

    @Test void rollingLimitIsSharedByEveryWriter() {
        UUID owner=user();
        for (int i=0;i<30;i++) service.save(owner,payload(i,""));
        assertThatThrownBy(()->service.save(owner,payload(30,""))).hasMessage("SAVE_LIMIT");
    }

    private UUID user() {
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO platform.users(id,email,status,email_verified_at) VALUES (?,?,'ACTIVE',now())",id,id+"@example.test");
        return id;
    }

    private static byte[] payload(long revision, String fields) {
        return ("{\"expectedRevision\":"+revision+",\"document\":{\"schemaVersion\":1"+fields+"}}")
                .getBytes(StandardCharsets.UTF_8);
    }

    @Test void incompleteDraftSurvivesJsonbAndRemainsPrivate() {
        var cv = CvCodec.parse(payload(0,",\"projects\":[{\"name\":\"Course planner\"}]")).document();
        var owner = user();
        db.update("INSERT INTO platform.cvs(user_id,schema_version,draft,draft_revision) VALUES (?,1,?::jsonb,1)",
                owner,CvCodec.encode(cv));
        String stored = db.queryForObject("SELECT draft::text FROM platform.cvs WHERE user_id=?",String.class,owner);
        assertThat(CvCodec.decode(stored)).isEqualTo(cv); // JSONB can rearrange keys without changing their meaning.
        assertThat(cv.education()).isEmpty();
        assertThat(cv.settings().publicFields()).isEmpty();
        assertThat(cv.settings().indexable()).isFalse();
        assertThat(cv.projects().getFirst().name()).isEqualTo("Course planner");
    }

    @Test void rejectsInvalidAndOversizedContent() {
        for (String fields : List.of(",\"schemaVersion\":2",",\"owner\":\"somebody\"",
                ",\"personal\":{\"fullName\":9}",",\"projects\":[{\"url\":\"javascript:alert(1)\"}]",
                ",\"skills\":[null]",",\"settings\":{\"theme\":\"purple\"}",",\"settings\":{\"indexable\":\"true\"}",
                ",\"experience\":[{\"start\":\"2026-03\",\"end\":\"2024-02\"}]",
                ",\"personal\":{\"summary\":\""+"x".repeat(1501)+"\"}",
                ",\"projects\":["+"{},".repeat(25)+"{}]",
                ",\"projects\":["+("{\"description\":\""+"界".repeat(1500)+"\"},").repeat(24)+"{}],\"additional\":["+
                    ("{\"details\":\""+"界".repeat(1500)+"\"},").repeat(24)+"{}],\"personal\":{\"summary\":\""+"a".repeat(50000)+"\"}")) {
            assertThatThrownBy(() -> CvCodec.parse(payload(0,fields))).isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Invalid CV");
        }
    }
}
