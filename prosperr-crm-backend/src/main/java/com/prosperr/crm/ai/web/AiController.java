package com.prosperr.crm.ai.web;

import com.prosperr.crm.ai.application.CallNoteService;
import com.prosperr.crm.ai.application.CardScanService;
import com.prosperr.crm.ai.application.HelpChatService;
import com.prosperr.crm.ai.application.FormFillService;
import com.prosperr.crm.shared.security.CurrentUser;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;

@RestController
@RequestMapping("/api/ai")
public class AiController {
    private final CallNoteService callNotes;
    private final FormFillService forms;
    private final CardScanService cards;
    private final HelpChatService help;
    private final CurrentUser current;

    public AiController(CallNoteService callNotes, FormFillService forms, CardScanService cards, HelpChatService help, CurrentUser current) {
        this.callNotes = callNotes; this.forms = forms; this.cards = cards; this.help = help; this.current = current;
    }

    /** Visiting card photo (JPG/PNG) to contact fields, with confidence and duplicate matches. Saves nothing. */
    @PostMapping(value = "/card", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> scanCard(@RequestPart("image") MultipartFile image) throws IOException {
        return cards.scan(current.get().userId(), image.getBytes(), image.getOriginalFilename(), image.getContentType());
    }

    record HelpQuestion(String question, java.util.List<HelpChatService.Turn> history, String page) {}

    /** Ask Prosperr: how-to answers about the CRM for BDRs, from the BDR guide only. */
    @PostMapping("/help")
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('BDR')")
    public HelpChatService.Answer help(@RequestBody HelpQuestion body) {
        return help.ask(current.get().userId(), body.question(), body.history(), body.page());
    }

    @GetMapping("/help/suggestions")
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('BDR')")
    public Map<String, Object> helpInfo() { return Map.of("enabled", help.enabled(), "suggestions", HelpChatService.suggestions()); }

    /** Lets the UI hide AI buttons when the server has no key. */
    @GetMapping("/status")
    public Map<String, Boolean> status() { return Map.of("voiceNotes", callNotes.enabled()); }

    /** Voice note (16 kHz WAV) to suggested call-log fields. Nothing is saved here. */
    @PostMapping(value = "/call-note", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public CallNoteService.Suggestion fromAudio(@RequestPart("audio") MultipartFile audio) throws IOException {
        return callNotes.fromAudio(current.get().userId(), audio.getBytes());
    }

    /** Typed note to suggested call-log fields. */
    @PostMapping(value = "/call-note", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CallNoteService.Suggestion fromText(@RequestBody Map<String, String> body) {
        return callNotes.fromText(current.get().userId(), body.get("text"));
    }

    /** Voice note to suggested values for the MEETING, STAKEHOLDER or SQL form. Nothing is saved here. */
    @PostMapping(value = "/fill/{form}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> fillAudio(@PathVariable FormFillService.Form form, @RequestPart("audio") MultipartFile audio) throws IOException {
        return forms.fromAudio(current.get().userId(), form, audio.getBytes());
    }

    /** Typed or pasted text (an e-mail signature, meeting notes...) to suggested form values. */
    @PostMapping(value = "/fill/{form}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> fillText(@PathVariable FormFillService.Form form, @RequestBody Map<String, String> body) {
        return forms.fromText(current.get().userId(), form, body.get("text"));
    }
}