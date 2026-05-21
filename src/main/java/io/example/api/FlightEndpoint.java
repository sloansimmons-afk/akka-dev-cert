package io.example.api;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import akka.http.javadsl.model.HttpResponse;
import akka.javasdk.annotations.Acl;
import akka.javasdk.annotations.http.Delete;
import akka.javasdk.annotations.http.Get;
import akka.javasdk.annotations.http.HttpEndpoint;
import akka.javasdk.annotations.http.Post;
import akka.javasdk.client.ComponentClient;
import akka.javasdk.http.AbstractHttpEndpoint;
import akka.javasdk.http.HttpException;
import akka.javasdk.http.HttpResponses;
import io.example.application.BookingSlotEntity;
import io.example.application.FlightConditionsAgent;
import io.example.application.ParticipantSlotsView;
import io.example.application.ParticipantSlotsView.SlotList;
import io.example.domain.Participant;
import io.example.domain.Participant.ParticipantType;
import io.example.domain.Timeslot;

@Acl(allow = @Acl.Matcher(principal = Acl.Principal.INTERNET))
@HttpEndpoint("/flight")
public class FlightEndpoint extends AbstractHttpEndpoint {
    private final Logger log = LoggerFactory.getLogger(FlightEndpoint.class);

    private final ComponentClient componentClient;

    public FlightEndpoint(ComponentClient componentClient) {
        this.componentClient = componentClient;
    }

    private void validateSlotId(String slotId) {
        if (slotId == null || slotId.isBlank()) {
            throw HttpException.badRequest("slotId is required");
        }
        try {
            LocalDateTime.parse(slotId, DateTimeFormatter.ofPattern("yyyy-MM-dd-HH"));
        } catch (Exception e) {
            throw HttpException.badRequest("slotId must use format yyyy-MM-dd-HH");
        }
    }

    private void validateBookingRequest(BookingRequest request) {
        if (request == null) {
            throw HttpException.badRequest("request body is required");
        }
        if (request.bookingId() == null || request.bookingId().isBlank()) {
            throw HttpException.badRequest("bookingId is required");
        }
        if (request.studentId() == null || request.studentId().isBlank()) {
            throw HttpException.badRequest("studentId is required");
        }
        if (request.aircraftId() == null || request.aircraftId().isBlank()) {
            throw HttpException.badRequest("aircraftId is required");
        }
        if (request.instructorId() == null || request.instructorId().isBlank()) {
            throw HttpException.badRequest("instructorId is required");
        }
    }

    private void validateAvailabilityRequest(AvailabilityRequest request) {
        if (request == null) {
            throw HttpException.badRequest("request body is required");
        }

        if (request.participantId() == null || request.participantId().isBlank()) {
            throw HttpException.badRequest("participantId is required");
        }

        if (request.participantType() == null || request.participantType().isBlank()) {
            throw HttpException.badRequest("participantType is required");
        }
    }

    // Creates a new booking. All three identified participants will
    // be considered booked for the given timeslot, if they are all
    // "available" at the time of booking.
    @Post("/bookings/{slotId}")
    public HttpResponse createBooking(String slotId, BookingRequest request) {
        log.info("Creating booking for slot {}: {}", slotId, request);
        validateSlotId(slotId);
        validateBookingRequest(request);
        
        // Implementation here
        FlightConditionsAgent.ConditionsReport report =
            componentClient
                .forAgent()
                .inSession(slotId + "-" + request.bookingId())
                .method(FlightConditionsAgent::query)
                .invoke(slotId);

        // FlightConditionsAgent.ConditionsReport report =
        //     new FlightConditionsAgent.ConditionsReport(
        //         slotId,
        //         true);

        if (!Boolean.TRUE.equals(report.meetsRequirements())) {
            throw HttpException.badRequest(
                "flight conditions do not meet requirements");
        }

        componentClient
            .forEventSourcedEntity(slotId)
            .method(BookingSlotEntity::bookSlot)
            .invoke(
                new BookingSlotEntity.Command.BookReservation(
                    request.studentId().trim(),
                    request.aircraftId().trim(),
                    request.instructorId().trim(),
                    request.bookingId().trim()));

        // Make sure to get a flight conditions report from the AI agent and use that
        // to decide if the booking can be created

        return HttpResponses.created();
    }

    // Cancels an existing booking. Note that both the slot
    // ID and the booking ID are required.
    @Delete("/bookings/{slotId}/{bookingId}")
    public HttpResponse cancelBooking(String slotId, String bookingId) {
        log.info("Canceling booking id {}", bookingId);
        validateSlotId(slotId);
        // Add booking cancellation code
        componentClient
            .forEventSourcedEntity(slotId)
            .method(BookingSlotEntity::cancelBooking)
            .invoke(bookingId);

        return HttpResponses.ok();
    }

    // Retrieves all slots in which a given participant has the supplied status.
    // Used to retrieve bookings and slots in which the participant is available
    @Get("/slots/{participantId}/{status}")
    public SlotList slotsByStatus(String participantId, String status) {

        String normalizedStatus = status.trim().toLowerCase();

        if (!normalizedStatus.equals("available") && !normalizedStatus.equals("booked")) {
            throw HttpException.badRequest("status must be available or booked");
        }

        return componentClient
            .forView()
            .method(ParticipantSlotsView::getSlotsByParticipantAndStatus)
            .invoke(
                new ParticipantSlotsView.ParticipantStatusInput(
                    participantId,
                    normalizedStatus));
    }

    // Returns the internal availability state for a given slot
    @Get("/availability/{slotId}")
    public Timeslot getSlot(String slotId) {
        validateSlotId(slotId);
        return componentClient
            .forEventSourcedEntity(slotId)
            .method(BookingSlotEntity::getSlot)
            .invoke();
    }

    // Indicates that the supplied participant is available for booking
    // within the indicated time slot
    @Post("/availability/{slotId}")
    public HttpResponse markAvailable(String slotId, AvailabilityRequest request) {
        validateSlotId(slotId);
        validateAvailabilityRequest(request);

        ParticipantType participantType;

        try {
            participantType = ParticipantType.valueOf(request.participantType().trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            log.warn("Bad participant type {}", request.participantType());
            throw HttpException.badRequest("invalid participant type");
        } 

        log.info("Marking timeslot available for entity {}", slotId);

        componentClient
            .forEventSourcedEntity(slotId)
            .method(BookingSlotEntity::markSlotAvailable)
            .invoke(
                new BookingSlotEntity.Command.MarkSlotAvailable(
                    new Participant(request.participantId().trim(), participantType)));

        return HttpResponses.ok();
    }

    // Unmarks a slot as available for the given participant.
    @Delete("/availability/{slotId}")
    public HttpResponse unmarkAvailable(String slotId, AvailabilityRequest request) {
        validateSlotId(slotId);
        validateAvailabilityRequest(request);

        ParticipantType participantType;
        try {
            participantType = ParticipantType.valueOf(request.participantType().trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            log.warn("Bad participant type {}", request.participantType());
            throw HttpException.badRequest("invalid participant type");
        }

        componentClient
            .forEventSourcedEntity(slotId)
            .method(BookingSlotEntity::unmarkSlotAvailable)
            .invoke(
                new BookingSlotEntity.Command.UnmarkSlotAvailable(
                    new Participant(request.participantId().trim(), participantType)));

        return HttpResponses.ok();
    }

    // Public API representation of a booking request
    public record BookingRequest(
            String studentId, String aircraftId, String instructorId, String bookingId) {
    }

    // Public API representation of an availability mark/unmark request
    public record AvailabilityRequest(String participantId, String participantType) {
    }
}
