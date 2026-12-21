/*
 * Copyright 2019 EPAM Systems
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.epam.ta.reportportal.binary.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.epam.reportportal.commons.ContentTypeResolver;
import com.epam.ta.reportportal.binary.CreateLogAttachmentService;
import com.epam.ta.reportportal.binary.DataStoreService;
import com.epam.ta.reportportal.dao.AttachmentRepository;
import com.epam.ta.reportportal.entity.attachment.AttachmentMetaInfo;
import com.epam.ta.reportportal.filesystem.FilePathGenerator;
import com.epam.ta.reportportal.util.FeatureFlagHandler;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.multipart.MultipartFile;

/**
 * Regression test for the attachment path-traversal fix: the attacker-controlled multipart part
 * name must never reach the storage key.
 */
class AttachmentBinaryDataServiceImplPathTraversalTest {

  private final ContentTypeResolver contentTypeResolver = mock(ContentTypeResolver.class);
  private final FilePathGenerator filePathGenerator = mock(FilePathGenerator.class);
  private final DataStoreService dataStoreService = mock(DataStoreService.class);
  private final AttachmentRepository attachmentRepository = mock(AttachmentRepository.class);
  private final CreateLogAttachmentService createLogAttachmentService =
      mock(CreateLogAttachmentService.class);
  private final FeatureFlagHandler featureFlagHandler = mock(FeatureFlagHandler.class);

  private final AttachmentBinaryDataServiceImpl service = new AttachmentBinaryDataServiceImpl(
      contentTypeResolver, filePathGenerator, dataStoreService, attachmentRepository,
      createLogAttachmentService, featureFlagHandler);

  @Test
  void saveAttachment_doesNotLetTheMultipartPartNameReachTheStorageKey() throws Exception {

    //given: a multipart part whose NAME is a path-traversal payload
    String payload = "../../../../../../etc/ld.so.preload";
    MultipartFile file = mock(MultipartFile.class);
    when(file.getName()).thenReturn(payload);
    when(file.getContentType()).thenReturn("text/plain");
    when(file.getSize()).thenReturn(3L);
    when(file.getInputStream()).thenAnswer(
        invocation -> new ByteArrayInputStream("poc".getBytes(StandardCharsets.UTF_8)));

    when(filePathGenerator.generate(any(AttachmentMetaInfo.class)))
        .thenReturn("1/2018-5/271b5881-9a62-4df4-b477-335a96acbe14");

    ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
    when(dataStoreService.save(keyCaptor.capture(), any(InputStream.class))).thenReturn("file-id");

    AttachmentMetaInfo metaInfo = AttachmentMetaInfo.builder()
        .withProjectId(1L)
        .withLaunchUuid("271b5881-9a62-4df4-b477-335a96acbe14")
        .withLogUuid("5a2e7b0e-1a2b-3c4d-5e6f-708192a3b4c5")
        .build();

    //when:
    service.saveAttachment(metaInfo, file);

    //then: the stored key carries neither the payload nor any ".." / leading-slash escape
    String storageKey = keyCaptor.getValue();
    assertThat(storageKey).doesNotContain(payload);
    assertThat(storageKey).doesNotContain("etc/ld.so.preload");
    assertThat(storageKey).doesNotContain("..");
    assertThat(storageKey).doesNotStartWith("/");
  }

  @Test
  void saveAttachment_sanitizesATraversalPayloadCarriedInTheLogUuid() throws Exception {

    //given: an ordinary part name but a traversal payload smuggled through the log uuid
    MultipartFile file = mock(MultipartFile.class);
    when(file.getName()).thenReturn("file");
    when(file.getContentType()).thenReturn("text/plain");
    when(file.getSize()).thenReturn(3L);
    when(file.getInputStream()).thenAnswer(
        invocation -> new ByteArrayInputStream("poc".getBytes(StandardCharsets.UTF_8)));

    when(filePathGenerator.generate(any(AttachmentMetaInfo.class)))
        .thenReturn("1/2018-5/271b5881-9a62-4df4-b477-335a96acbe14");

    ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
    when(dataStoreService.save(keyCaptor.capture(), any(InputStream.class))).thenReturn("file-id");

    AttachmentMetaInfo metaInfo = AttachmentMetaInfo.builder()
        .withProjectId(1L)
        .withLaunchUuid("271b5881-9a62-4df4-b477-335a96acbe14")
        .withLogUuid("/../../../tmp/evil")
        .build();

    //when:
    service.saveAttachment(metaInfo, file);

    //then:
    String storageKey = keyCaptor.getValue();
    assertThat(storageKey).doesNotContain("..");
    assertThat(storageKey).doesNotContain("tmp/evil");
  }
}
