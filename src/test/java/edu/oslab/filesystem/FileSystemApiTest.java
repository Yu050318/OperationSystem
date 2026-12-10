package edu.oslab.filesystem;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.junit.jupiter.api.BeforeEach;

import java.nio.file.Path;
import java.util.UUID;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class FileSystemApiTest {
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        DiskFileSystem fs = new DiskFileSystem(Path.of("target", "api-test-" + UUID.randomUUID(), "disk"));
        mvc = MockMvcBuilders.standaloneSetup(new FileSystemController(fs))
                .setControllerAdvice(new FileSystemErrorHandler())
                .build();
    }

    @Test
    void servesTreeEntriesAndOperations() throws Exception {
        mvc.perform(post("/api/fs/operations").contentType(APPLICATION_JSON)
                        .content("{\"operation\":\"mkdir\",\"path\":\"/api\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/fs/operations").contentType(APPLICATION_JSON)
                        .content("{\"operation\":\"create\",\"path\":\"/api/a.tx\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/fs/operations").contentType(APPLICATION_JSON)
                        .content("{\"operation\":\"write\",\"path\":\"/api/a.tx\",\"content\":\"hello\"}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/fs/entries").param("path", "/api"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].open").value(true))
                .andExpect(jsonPath("$[0].openMode").value("write"))
                .andExpect(jsonPath("$[0].startBlock").exists())
                .andExpect(jsonPath("$[0].lengthBlocks").value(1));
        mvc.perform(post("/api/fs/operations").contentType(APPLICATION_JSON)
                        .content("{\"operation\":\"close\",\"path\":\"/api/a.tx\"}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/fs/entries").param("path", "/api"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].name").value("a.tx"))
                .andExpect(jsonPath("$[0].open").value(false));
        mvc.perform(post("/api/fs/operations").contentType(APPLICATION_JSON)
                        .content("{\"operation\":\"type\",\"path\":\"/api/a.tx\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").value("hello"));
        mvc.perform(get("/api/fs/blocks")).andExpect(status().isOk())
                .andExpect(jsonPath("$.blockCount").value(128))
                .andExpect(jsonPath("$.openFiles").value(0))
                .andExpect(jsonPath("$.openFileLimit").value(5))
                .andExpect(jsonPath("$.blocks[4].fatNext").value(255));
    }

    @Test
    void mapsInvalidPathsToBadRequest() throws Exception {
        mvc.perform(post("/api/fs/operations").contentType(APPLICATION_JSON)
                        .content("{\"operation\":\"mkdir\",\"path\":\"relative\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").exists());
    }
}
