package com.simbirsoft.partners.staffing.application;

import com.simbirsoft.partners.access.application.PartnerPrincipal;
import com.simbirsoft.partners.access.application.StaffPrincipal;
import com.simbirsoft.partners.access.application.StaffRoleLookup;
import com.simbirsoft.partners.document.application.CandidateCv;
import com.simbirsoft.partners.document.application.StaffingDeliveryDocuments;
import com.simbirsoft.partners.staffing.domain.StaffingRequest;
import com.simbirsoft.partners.staffing.domain.StaffingRequestStatus;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StaffingDeliveryServiceTest {
    @Mock StaffingRequestStore requests;
    @Mock StaffingRequestService partnerRequests;
    @Mock StaffingCandidateLinkStore links;
    @Mock StaffingDeliveryDocuments documents;
    @Mock CandidateCv internalCv;
    @Mock StaffRoleLookup roles;
    @InjectMocks StaffingDeliveryService service;

    @Test void requiresSeparateSendPermission() {
        var requestId = UUID.randomUUID();
        assertThatThrownBy(() -> service.send(new StaffPrincipal("resource-manager"), requestId, 0))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(requests, documents);
    }

    @Test void refusesStaleVersionWithoutPublishingFiles() {
        var requestId = UUID.randomUUID();
        var request = mock(StaffingRequest.class);
        when(request.status()).thenReturn(StaffingRequestStatus.SELECTION_COMPLETED);
        when(request.version()).thenReturn(3L);
        when(roles.hasPermission("presale", "staffing.cv.send")).thenReturn(true);
        when(requests.findAny(requestId)).thenReturn(Optional.of(request));

        assertThatThrownBy(() -> service.send(new StaffPrincipal("presale"), requestId, 2))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verifyNoInteractions(documents);
        verify(requests, never()).saveAndFlush(any());
    }

    @Test void deniesPartnerDownloadBeforeSendWithoutReadingDraftStorage() {
        var requestId = UUID.randomUUID();
        var principal = mock(PartnerPrincipal.class);
        var request = mock(StaffingRequest.class);
        when(request.status()).thenReturn(StaffingRequestStatus.SELECTION_COMPLETED);
        when(partnerRequests.get(principal, requestId)).thenReturn(request);

        assertThat(service.partnerFiles(principal, requestId)).isEmpty();
        assertThatThrownBy(() -> service.partnerDownload(principal, requestId, UUID.randomUUID()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        verifyNoInteractions(documents);
    }
}
