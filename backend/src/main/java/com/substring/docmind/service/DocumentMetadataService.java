package com.substring.docmind.service;

import com.substring.docmind.dto.DocumentMetadataDto;
import com.substring.docmind.dto.DocumentResponseDto;
import com.substring.docmind.entity.DocumentMetadata;
import com.substring.docmind.entity.DocumentStatus;
import com.substring.docmind.entity.User;
import com.substring.docmind.exception.DocumentProcessingException;
import com.substring.docmind.exception.ResourceNotFoundException;
import com.substring.docmind.repository.DocumentMetadataRepo;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.modelmapper.ModelMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DocumentMetadataService {


    private static final Logger log = LoggerFactory.getLogger(DocumentMetadataService.class);

    private final DocumentMetadataRepo documentMetadataRepo;
    private final DocumentParserService parserService;
    private final DocumentIngestionService ingestionService;
    private final ModelMapper modelMapper;
    private final JdbcTemplate jdbcTemplate;
    private final com.substring.docmind.config.AppProperties appProperties;


    //method to upload and parse document
    @Transactional
    public DocumentResponseDto uploadAndProcess(MultipartFile file, User user) {

        String fileName = file.getOriginalFilename() != null ? file.getOriginalFilename() : "document";
        String contentType = file.getContentType() != null ? file.getContentType() : "application/pdf";
        if (!fileName.toLowerCase(java.util.Locale.ROOT).endsWith(".pdf")) {
            throw new DocumentProcessingException("Only PDF files are supported.");
        }
        if (file.isEmpty() || file.getSize() > 25L * 1024 * 1024) {
            throw new DocumentProcessingException("PDF must be non-empty and no larger than 25 MB.");
        }

        //document meta data create
        //storing the user detail with document metadata
        DocumentMetadata documentMetadata = DocumentMetadata
                .builder()
                .filename(fileName)
                .contentType(contentType)
                .status(DocumentStatus.UPLOADING)
                .fileSize(file.getSize())
                .createdAt(LocalDateTime.now())
                .user(user)
                .build();


        documentMetadata = documentMetadataRepo.save(documentMetadata);
        List<Document> parsedDocs = null;
        int chunksCreated = 0;

        try {
            //parse the file
            parsedDocs = parserService.parse(file);

            //ingest service
            chunksCreated = ingestionService.ingest(documentMetadata, parsedDocs);
        } catch (DocumentProcessingException e) {
            log.info("Cleaning up metadata and any partial vectors after PDF processing failed");
            try {
                jdbcTemplate.update(
                        "DELETE FROM " + vectorTableName() + " WHERE metadata->>'documentId' = ? AND metadata->>'userId' = ?",
                        documentMetadata.getId().toString(), user.getId().toString());
            } catch (Exception cleanupError) {
                log.warn("Could not clean partial vectors for document {}", documentMetadata.getId(), cleanupError);
            }
            documentMetadataRepo.delete(documentMetadata);
            throw e;
        }


        //documentMetadata.setTotalChunks(chunksCreated);
        //save the document metadata


        return DocumentResponseDto.builder()
                .id(documentMetadata.getId())
                .fileName(documentMetadata.getFilename())
                .fileSize(documentMetadata.getFileSize())
                .chunksCreated(chunksCreated)
                .status(documentMetadata.getStatus())
                .message("Document successfully processed and indexed.")
                .userId(user.getId())
                .build();


    }

    public List<DocumentResponseDto> uploadMultipleDocuments(List<MultipartFile> files, User user) {


        List<DocumentResponseDto> responseDtos = new ArrayList<>();

        for (MultipartFile file : files) {
            DocumentResponseDto result = this.uploadAndProcess(file, user);
            responseDtos.add(result);
        }

        return responseDtos;


    }


    //    to get all the documents: This method is useful for admin
    public List<DocumentMetadataDto> getAllDocuments() {

        List<DocumentMetadata> allDocuments = documentMetadataRepo.findAllByOrderByCreatedAtDesc();
        return allDocuments.stream()
                .map(documentMetadata -> modelMapper.map(documentMetadata, DocumentMetadataDto.class))
                .toList();

    }

    public List<DocumentMetadataDto> getAllDocumentsByUser(User user) {
        List<DocumentMetadata> documents = documentMetadataRepo.findByUserOrderByCreatedAtDesc(user);
        return documents.stream()
                .map(documentMetadata -> modelMapper.map(documentMetadata, DocumentMetadataDto.class))
                .toList();
    }

    public DocumentMetadataDto getDocumentById(UUID id, User user) {
        DocumentMetadata documentMetadata = documentMetadataRepo.findByIdAndUser(id, user)
                .orElseThrow(() -> new ResourceNotFoundException("Document not found."));
        return modelMapper.map(documentMetadata, DocumentMetadataDto.class);
    }

    @Transactional
    public void deleteDocument(UUID id, User user) {
        DocumentMetadata documentMetadata = documentMetadataRepo.findByIdAndUser(id, user)
                .orElseThrow(() -> new ResourceNotFoundException("Document not found."));

        // Remove vectors first so a failed vector deletion does not leave orphaned searchable chunks.
        String deleteVectorsSql = "DELETE FROM " + vectorTableName() + " WHERE metadata->>'documentId' = ? AND metadata->>'userId' = ?";
        int deletedCount = jdbcTemplate.update(deleteVectorsSql, id.toString(), user.getId().toString());
        log.info("Deleted {} vector chunks for document id {} ", deletedCount, id);
        documentMetadataRepo.delete(documentMetadata);
    }

    private String vectorTableName() {
        String tableName = appProperties.getRag().getVectorTableName();
        if (tableName == null || !tableName.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            throw new IllegalStateException("Invalid PGVector table name configuration.");
        }
        return tableName;
    }

}
