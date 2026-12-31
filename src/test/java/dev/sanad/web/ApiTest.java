package dev.sanad.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.sanad.FakeModels;
import dev.sanad.FakeModels.ScriptedChatModel;
import dev.sanad.library.DocumentInfo;
import dev.sanad.library.DocumentLibrary;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/** The whole application on two small PDFs written by the test, with stand-ins for the models. */
@SpringBootTest(properties = {"spring.ai.model.chat=none", "spring.ai.model.embedding=none",
    "sanad.retrieval.mode=SEMANTIC", "sanad.retrieval.min-similarity=0.15", "sanad.embedding.query-prefix="})
@AutoConfigureMockMvc
@Import(FakeModels.class)
class ApiTest {

    @TempDir
    static Path directory;

    @Autowired
    MockMvc web;
    @Autowired
    ScriptedChatModel llm;
    @Autowired
    DocumentLibrary library;

    @DynamicPropertySource
    static void useTemporaryDirectories(DynamicPropertyRegistry registry) throws IOException {
        Path corpus = Files.createDirectories(directory.resolve("corpus"));
        Files.write(corpus.resolve("leave.pdf"), pdf("Employees receive twenty paid holiday days every calendar year.",
                "Parental leave lasts 12 weeks for every employee."));
        Files.write(corpus.resolve("security.pdf"), pdf("Passwords must contain at least fourteen characters."));
        Files.writeString(corpus.resolve("sources.json"), """
                [{"file": "leave.pdf", "title": "Leave policy", "licence": "CC0", "source": "https://example.com"}]""");
        registry.add("sanad.corpus-dir", corpus::toString);
        registry.add("sanad.data-dir", () -> directory.resolve("data").toString());
    }

    @BeforeEach
    void waitForIndexing() throws InterruptedException {
        for (int i = 0; i < 100 && (library.isIndexing() || library.list().isEmpty()); i++) {
            Thread.sleep(50);
        }
        assertThat(library.list()).allMatch(document -> document.status() == DocumentInfo.Status.READY);
        llm.lastPrompt = null;
    }

    @Test
    void answersWithTheDocumentAndPageOfEachCitation() throws Exception {
        llm.reply = "Parental leave lasts 12 weeks [1].";

        ask("How long does parental leave last?")
                .andExpect(jsonPath("$.answered").value(true))
                .andExpect(jsonPath("$.text").value("Parental leave lasts 12 weeks [1]."))
                .andExpect(jsonPath("$.sources[0].title").value("Leave policy"))
                .andExpect(jsonPath("$.sources[0].cited").value(true))
                .andExpect(jsonPath("$.sources[0].passage.page").value(2))
                .andExpect(jsonPath("$.unverified", hasSize(0)));
        assertThat(llm.lastPrompt.getContents()).contains("[1] Leave policy, page 2").contains("Answer in English");
    }

    @Test
    void refusesInTheLanguageOfTheQuestionWhenTheModelFindsNothing() throws Exception {
        llm.reply = "NO_ANSWER";

        ask("Quelle est la durée du parental leave pour un employee ?")
                .andExpect(jsonPath("$.answered").value(false))
                .andExpect(jsonPath("$.reason").value("NOT_IN_PASSAGES"))
                .andExpect(jsonPath("$.text", containsString("Je ne sais pas")));
    }

    @Test
    void refusesAnAnswerWithoutCitation() throws Exception {
        llm.reply = "It lasts 12 weeks.";

        ask("How long does parental leave last?")
                .andExpect(jsonPath("$.answered").value(false))
                .andExpect(jsonPath("$.reason").value("NO_CITATION"));
    }

    @Test
    void doesNotCallTheModelWhenNothingIsClose() throws Exception {
        ask("Zebra?")
                .andExpect(jsonPath("$.reason").value("NOTHING_CLOSE"));
        assertThat(llm.lastPrompt).isNull();
    }

    @Test
    void flagsNumbersThatAreNotInTheCitedPassage() throws Exception {
        llm.reply = "Parental leave lasts 30 weeks [1].";

        ask("How long does parental leave last?").andExpect(jsonPath("$.unverified", hasItem("30")));
    }

    @Test
    void streamsSourcesThenTextThenTheAnswer() throws Exception {
        llm.reply = "Parental leave lasts 12 weeks [1].";
        MvcResult started = web.perform(post("/api/ask/stream").contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\": \"How long does parental leave last?\"}"))
                .andExpect(request().asyncStarted()).andReturn();
        started.getAsyncResult(5000);

        String events = web.perform(asyncDispatch(started)).andReturn().getResponse().getContentAsString();
        assertThat(events.indexOf("event:sources")).isLessThan(events.indexOf("event:text"));
        assertThat(events.indexOf("event:text")).isLessThan(events.indexOf("event:answer"));
    }

    @Test
    void neverStreamsTheRefusalKeyword() throws Exception {
        llm.reply = "NO_ANSWER";
        MvcResult started = web.perform(post("/api/ask/stream").contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\": \"How long does parental leave last?\"}")).andReturn();
        started.getAsyncResult(5000);

        String events = web.perform(asyncDispatch(started)).andReturn().getResponse().getContentAsString();
        assertThat(events).doesNotContain("event:text").doesNotContain("NO_ANSWER").contains("event:answer");
    }

    @Test
    void indexesAnUploadAndForgetsItOnceDeleted() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "../Parking rules.pdf", "application/pdf",
                pdf("Bicycles are parked behind the canteen building."));
        web.perform(multipart("/api/documents").file(file))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.title").value("Parking rules"));
        waitForIndexing();
        String search = "/api/search?mode=KEYWORD&q=bicycles";
        web.perform(get(search)).andExpect(jsonPath("$.passages", hasSize(1)));

        String id = library.list().stream().filter(DocumentInfo::uploaded).findFirst().orElseThrow().id();
        web.perform(delete("/api/documents/" + id)).andExpect(status().isNoContent());
        web.perform(get(search)).andExpect(jsonPath("$.passages", hasSize(0)));
    }

    @Test
    void refusesFilesThatAreNotPdfs() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "page.pdf", "application/pdf", "<html>".getBytes());

        web.perform(multipart("/api/documents").file(file))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("This file is not a PDF."));
    }

    @Test
    void protectsTheSampleCorpus() throws Exception {
        web.perform(delete("/api/documents/leave")).andExpect(status().isBadRequest());
    }

    @Test
    void drawsAPage() throws Exception {
        web.perform(get("/api/documents/leave/pages/2.png"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG));
        web.perform(get("/api/documents/leave/pages/9.png")).andExpect(status().isNotFound());
        web.perform(get("/api/documents/nothing/pages/1.png")).andExpect(status().isNotFound());
    }

    @Test
    void validatesTheQuestion() throws Exception {
        web.perform(post("/api/ask").contentType(MediaType.APPLICATION_JSON).content("{\"question\": \" \"}"))
                .andExpect(status().isBadRequest());
    }

    private ResultActions ask(String question) throws Exception {
        return web.perform(post("/api/ask").contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\": \"" + question + "\"}")).andExpect(status().isOk());
    }

    private static byte[] pdf(String... pages) throws IOException {
        try (PDDocument document = new PDDocument()) {
            for (String text : pages) {
                PDPage page = new PDPage();
                document.addPage(page);
                try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                    content.beginText();
                    content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    content.newLineAtOffset(72, 700);
                    content.showText(text);
                    content.endText();
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }
}
