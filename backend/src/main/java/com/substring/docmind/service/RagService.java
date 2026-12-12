package com.substring.docmind.service;

import com.substring.docmind.config.AppProperties;
import com.substring.docmind.dto.*;
import com.substring.docmind.entity.Conversation;
import com.substring.docmind.entity.User;
import com.substring.docmind.repository.ConversationRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class RagService {
    private static final Logger log = LoggerFactory.getLogger(RagService.class);
    public static final String NOT_FOUND_ANSWER =
            "The answer is not available in the uploaded document.";

    private final VectorStore vectorStore;
    private final AppProperties appProperties;
    private final ChatClient chatClient;
    private final ConversationRepository conversationRepository;

    public ChatResponseDto askQuestion(ChatRequestDto request, User user) {
        long startTime = System.currentTimeMillis();
        String conversationId = resolveConversationId(request.getConversationId());
        ensureConversationExists(conversationId, user, request.getQuestion());

        List<Document> retrieved = retrieveRelevantDocuments(
                request.getQuestion(), request.getDocumentId(), request.getTopK(),
                request.getMinSimilarity(), user);
        List<CitationDto> citations = retrieved.stream().map(this::mapToCitation).toList();

        // Do not call the LLM when retrieval provides no evidence.
        String answer = retrieved.isEmpty()
                ? NOT_FOUND_ANSWER
                : generateGroundedAnswer(request.getQuestion(), buildContextString(retrieved), conversationId);

        long elapsed = System.currentTimeMillis() - startTime;
        return ChatResponseDto.builder()
                .answer(answer)
                .conversationId(conversationId)
                .citations(citations)
                .responseTimeMs(elapsed)
                .build();
    }

    public Flux<String> streamQuestionAnswer(ChatRequestDto request, User user) {
        String conversationId = resolveConversationId(request.getConversationId());
        request.setConversationId(conversationId);
        ensureConversationExists(conversationId, user, request.getQuestion());

        List<Document> retrieved = retrieveRelevantDocuments(
                request.getQuestion(), request.getDocumentId(), request.getTopK(),
                request.getMinSimilarity(), user);
        if (retrieved.isEmpty()) {
            return Flux.just(NOT_FOUND_ANSWER, "[DONE]");
        }

        String context = buildContextString(retrieved);
        return chatClient.prompt()
                .system(s -> s.param("doc_context", context))
                .user(request.getQuestion())
                .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, conversationId))
                .stream()
                .content()
                .concatWith(Flux.just("[DONE]"));
    }

    private String generateGroundedAnswer(String question, String context, String conversationId) {
        String answer = chatClient.prompt()
                .system(s -> s.param("doc_context", context))
                .user(question)
                .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, conversationId))
                .call()
                .content();
        if (answer == null || answer.isBlank()) {
            return NOT_FOUND_ANSWER;
        }
        return answer.trim();
    }

    private String resolveConversationId(String requestedId) {
        return requestedId == null || requestedId.isBlank()
                ? UUID.randomUUID().toString()
                : requestedId;
    }

    private void ensureConversationExists(String conversationId, User user, String question) {
        var existing = conversationRepository.findById(conversationId);
        if (existing.isPresent()) {
            if (!existing.get().getUser().getId().equals(user.getId())) {
                throw new AccessDeniedException("This conversation does not belong to the authenticated user.");
            }
            return;
        }

        String title = question.length() > 50 ? question.substring(0, 47) + "..." : question;
        conversationRepository.save(Conversation.builder()
                .id(conversationId)
                .title(title)
                .user(user)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build());
    }

    private String buildContextString(List<Document> documents) {
        if (documents == null || documents.isEmpty()) return "";
        return documents.stream().map(doc -> {
            Map<String, Object> metadata = doc.getMetadata();
            String fileName = String.valueOf(metadata.getOrDefault("fileName", "Unknown PDF"));
            Object page = metadata.getOrDefault("pageNumber",
                    metadata.getOrDefault("page_number", "Unknown"));
            return "[Source: " + fileName + " | Page: " + page + "]\n"
                    + doc.getText();
        }).collect(Collectors.joining("\n\n--- DOCUMENT CHUNK ---\n\n"));
    }

    public SearchResultDto searchSimilarChunks(SearchRequestDto request, User user) {
        List<Document> matches = retrieveRelevantDocuments(
                request.getQuery(), request.getDocumentId(), request.getTopK(),
                request.getSimilaritySearch(), user);
        List<CitationDto> citations = matches.stream().map(this::mapToCitation).toList();
        return SearchResultDto.builder()
                .query(request.getQuery())
                .totalMatches(citations.size())
                .matches(citations)
                .build();
    }

    private CitationDto mapToCitation(Document document) {
        Map<String, Object> metadata = document.getMetadata();
        UUID documentId = null;
        try {
            Object rawId = metadata.get("documentId");
            if (rawId != null) documentId = UUID.fromString(rawId.toString());
        } catch (IllegalArgumentException ignored) { }

        Integer chunkIndex = asInteger(metadata.get("chunkIndex"));
        Integer pageNumber = asInteger(metadata.getOrDefault("pageNumber", metadata.get("page_number")));
        Double score = null;
        if (metadata.get("distance") instanceof Number distance) {
            score = 1.0 - distance.doubleValue();
        }

        return CitationDto.builder()
                .documentId(documentId)
                .fileName(String.valueOf(metadata.getOrDefault("fileName", "Unknown PDF")))
                .chunkIndex(chunkIndex)
                .pageNumber(pageNumber)
                .snippet(document.getText())
                .similarityScore(score)
                .metadata(metadata)
                .build();
    }

    private Integer asInteger(Object value) {
        if (value instanceof Number number) return number.intValue();
        if (value != null) {
            try { return Integer.parseInt(value.toString()); }
            catch (NumberFormatException ignored) { }
        }
        return null;
    }

    private List<Document> retrieveRelevantDocuments(
            String query, UUID documentId, Integer topK, Double requestedThreshold, User user) {
        int effectiveTopK = topK != null && topK > 0
                ? Math.min(topK, 20) : appProperties.getRag().getTopK();
        double threshold = requestedThreshold != null
                ? requestedThreshold : appProperties.getRag().getSimilarityThreshold();

        FilterExpressionBuilder builder = new FilterExpressionBuilder();
        Filter.Expression filter = documentId != null
                ? builder.and(
                    builder.eq("userId", user.getId().toString()),
                    builder.eq("documentId", documentId.toString())).build()
                : builder.eq("userId", user.getId().toString()).build();

        SearchRequest search = SearchRequest.builder()
                .query(query)
                .topK(effectiveTopK)
                .similarityThreshold(Math.max(0.0, Math.min(threshold, 1.0)))
                .filterExpression(filter)
                .build();

        try {
            List<Document> results = vectorStore.similaritySearch(search);
            if (results == null || results.isEmpty()) return Collections.emptyList();
            // Defensive isolation check in addition to the PGVector metadata filter.
            return results.stream()
                    .filter(doc -> user.getId().toString().equals(
                            String.valueOf(doc.getMetadata().get("userId"))))
                    .filter(doc -> documentId == null || documentId.toString().equals(
                            String.valueOf(doc.getMetadata().get("documentId"))))
                    .toList();
        } catch (Exception e) {
            log.error("PGVector similarity search failed for user {} and document {}", user.getId(), documentId, e);
            throw new IllegalStateException("Document search failed. Check PostgreSQL/PGVector and embedding configuration.", e);
        }
    }
}
