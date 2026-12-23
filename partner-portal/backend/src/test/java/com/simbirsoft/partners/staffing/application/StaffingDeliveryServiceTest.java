package com.simbirsoft.partners.staffing.application;

import com.simbirsoft.partners.access.application.PartnerPrincipal;
import com.simbirsoft.partners.document.application.StaffingDeliveryDocuments;
import com.simbirsoft.partners.staffing.domain.StaffingRequest;
import com.simbirsoft.partners.staffing.domain.StaffingRequestStatus;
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
    @Mock StaffingRequestService partnerRequests;
    @Mock StaffingCandidateLinkStore links;
    @Mock StaffingDeliveryDocuments documents;
    @InjectMocks StaffingDeliveryService service;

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
