package local.aeion.forum;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.restassured.http.ContentType;
import io.restassured.response.ExtractableResponse;
import io.restassured.response.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Feature 001 over HTTP, on the application's own port, against a database created for this class.
 *
 * The point of running the real server is that the wire shape is part of the feature: a setting
 * that answers {@code updated_ns} when written and {@code updatedNs} when read is a trap for every
 * client, so the test pins both directions to one shape. Reads are public, and only the owner
 * writes: an anonymous caller answers 401 and a member 403, and neither changes a stored value.
 * The owner is the first account of this profile's fresh database, so its authority is real
 * rather than assumed.
 */
@QuarkusTest
@TestProfile(SettingsProfile.class)
@WithTestResource(QuarkusTestDatabase.class)
class SettingsResourceTest {

    private static final String PASSWORD = "correct-horse-battery";
    /** A signed-cookie shape no key issued: the guard lets it pass and the resource refuses it. */
    private static final String FORGED = "A".repeat(43) + "." + "B".repeat(43);

    private static String ownerCookie;
    private static String ownerCsrf;

    @BeforeEach
    void ensureOwner() {
        if (ownerCookie != null) {
            return;
        }
        String name = register("ow");
        ExtractableResponse<Response> issued = login(name);
        assertEquals("owner", issued.path("role"),
                "the first account of a fresh forum must be the owner");
        ownerCookie = issued.cookie(AuthService.COOKIE);
        ownerCsrf = issued.path("csrf");
        assertTrue(ownerCsrf != null && !ownerCsrf.isBlank());
    }

    /** Register a handle this suite's database has not met and return it. */
    private static String register(String prefix) {
        String name = prefix + System.nanoTime();
        given().contentType(ContentType.JSON)
                .body("{\"username\":\"" + name + "\",\"password\":\"" + PASSWORD + "\"}")
                .when().post("/api/auth/register")
                .then().statusCode(201);
        return name;
    }

    /** Log an existing handle in and keep both halves: cookie and CSRF token. */
    private static ExtractableResponse<Response> login(String username) {
        return given().contentType(ContentType.JSON)
                .body("{\"username\":\"" + username + "\",\"password\":\"" + PASSWORD + "\"}")
                .when().post("/api/auth/login")
                .then().statusCode(200)
                .extract();
    }

    /** An owner write with the session cookie and its CSRF token. */
    private static ExtractableResponse<Response> ownerPut(String name, String body) {
        return given().cookie(AuthService.COOKIE, ownerCookie)
                .header("X-CSRF-Token", ownerCsrf)
                .contentType(ContentType.JSON)
                .body(body)
                .when().put("/api/settings/" + name)
                .then().extract();
    }

    @Test
    void theOwnerWritesThenAnyoneReadsTheSameShape() {
        given().cookie(AuthService.COOKIE, ownerCookie)
                .header("X-CSRF-Token", ownerCsrf)
                .contentType(ContentType.JSON)
                .body("{\"value\":\"Agora\"}")
                .when().put("/api/settings/forum.name")
                .then().statusCode(200)
                .body("name", equalTo("forum.name"))
                .body("value", equalTo("Agora"))
                .body("updated_ns", notNullValue())
                .body("updatedNs", nullValue());

        // Reads stay public: no cookie is needed to see what the owner configured.
        given()
                .when().get("/api/settings/forum.name")
                .then().statusCode(200)
                .body("name", equalTo("forum.name"))
                .body("value", equalTo("Agora"))
                .body("updated_ns", notNullValue());
    }

    @Test
    void anAnonymousWriteAnswers401AndNeitherCreatesNorOverwrites() {
        assertEquals(200, ownerPut("forum.motto", "{\"value\":\"Speak freely\"}").statusCode());

        // No cookie at all: the credential-less request the CSRF guard lets through.
        given().contentType(ContentType.JSON)
                .body("{\"value\":\"Defaced\"}")
                .when().put("/api/settings/forum.motto")
                .then().statusCode(401)
                .body("error", equalTo("unauthorized"));
        given().contentType(ContentType.JSON)
                .body("{\"value\":\"planted\"}")
                .when().put("/api/settings/anon.created")
                .then().statusCode(401)
                .body("error", equalTo("unauthorized"));
        // A forged cookie is unusable, so the guard passes it on and the resource refuses it.
        given().cookie(AuthService.COOKIE, FORGED)
                .contentType(ContentType.JSON)
                .body("{\"value\":\"Defaced\"}")
                .when().put("/api/settings/forum.motto")
                .then().statusCode(401)
                .body("error", equalTo("unauthorized"));
        // The caller is refused before validation, so an invalid value says nothing either.
        given().contentType(ContentType.JSON)
                .body("{\"value\":\"   \"}")
                .when().put("/api/settings/forum.motto")
                .then().statusCode(401)
                .body("error", equalTo("unauthorized"));

        given().when().get("/api/settings/forum.motto")
                .then().statusCode(200)
                .body("value", equalTo("Speak freely"));
        given().when().get("/api/settings/anon.created")
                .then().statusCode(404)
                .body("error", equalTo("unknown_setting"));
    }

    @Test
    void aMemberWriteWithAValidCsrfTokenAnswers403AndChangesNothing() {
        assertEquals(200, ownerPut("forum.banner", "{\"value\":\"Welcome\"}").statusCode());
        ExtractableResponse<Response> member = login(register("mb"));
        assertEquals("member", member.path("role"), "only the first account is the owner");
        String cookie = member.cookie(AuthService.COOKIE);
        String csrf = member.path("csrf");

        given().cookie(AuthService.COOKIE, cookie).header("X-CSRF-Token", csrf)
                .contentType(ContentType.JSON).body("{\"value\":\"Defaced\"}")
                .when().put("/api/settings/forum.banner")
                .then().statusCode(403)
                .body("error", equalTo("forbidden"));
        given().cookie(AuthService.COOKIE, cookie).header("X-CSRF-Token", csrf)
                .contentType(ContentType.JSON).body("{\"value\":\"planted\"}")
                .when().put("/api/settings/member.created")
                .then().statusCode(403)
                .body("error", equalTo("forbidden"));
        // The role is checked before validation, so an invalid value says nothing either.
        given().cookie(AuthService.COOKIE, cookie).header("X-CSRF-Token", csrf)
                .contentType(ContentType.JSON).body("{\"value\":\"   \"}")
                .when().put("/api/settings/forum.banner")
                .then().statusCode(403)
                .body("error", equalTo("forbidden"));

        given().when().get("/api/settings/forum.banner")
                .then().statusCode(200)
                .body("value", equalTo("Welcome"));
        given().when().get("/api/settings/member.created")
                .then().statusCode(404)
                .body("error", equalTo("unknown_setting"));
    }

    @Test
    void anOwnerWriteWithoutItsCsrfTokenIsRefusedByTheGuard() {
        given().cookie(AuthService.COOKIE, ownerCookie)
                .contentType(ContentType.JSON).body("{\"value\":\"no token\"}")
                .when().put("/api/settings/owner.no-token")
                .then().statusCode(403)
                .body("error", equalTo("csrf_invalid"));
        given().when().get("/api/settings/owner.no-token")
                .then().statusCode(404)
                .body("error", equalTo("unknown_setting"));
    }

    @Test
    void answers404ForASettingThatWasNeverWritten() {
        given()
                .when().get("/api/settings/never.set")
                .then().statusCode(404)
                .body("error", equalTo("unknown_setting"));
    }

    @Test
    void refusesABlankValue() {
        ExtractableResponse<Response> refused = ownerPut("blank.name", "{\"value\":\"   \"}");
        assertEquals(400, refused.statusCode());
        assertEquals("invalid_value", refused.path("error"));
    }

    @Test
    void refusesAValueBeyondTheTextCap() {
        String tooLong = "x".repeat(4001);
        ExtractableResponse<Response> refused = ownerPut("long.name", "{\"value\":\"" + tooLong + "\"}");
        assertEquals(400, refused.statusCode());
        assertEquals("invalid_value", refused.path("error"));
    }
}
