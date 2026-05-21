package io.example.application;

import akka.Done;
import akka.javasdk.annotations.Component;
import akka.javasdk.eventsourcedentity.EventSourcedEntity;
import akka.javasdk.eventsourcedentity.EventSourcedEntityContext;
import io.example.domain.BookingEvent;
import io.example.domain.Participant;
import io.example.domain.Participant.ParticipantType;
import io.example.domain.Timeslot;
import io.example.domain.Timeslot.Booking;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;

@Component(id = "booking-slot")
public class BookingSlotEntity extends EventSourcedEntity<Timeslot, BookingEvent> {

    private final String entityId;

    public BookingSlotEntity(EventSourcedEntityContext context) {
        this.entityId = context.entityId();
    }

    public Effect<Done> markSlotAvailable(Command.MarkSlotAvailable cmd) {
        Participant p = cmd.participant();

        if (p == null || p.id() == null || p.id().isBlank() || p.participantType() == null) {
            return effects().error("invalid participant");
        }

        if (currentState().isWaiting(p.id(), p.participantType())) {
            return effects().reply(Done.done());
        }

        BookingEvent event =
            new BookingEvent.ParticipantMarkedAvailable(entityId, p.id(), p.participantType());

        return effects()
            .persist(event)
            .thenReply(__ -> Done.done());
    }

    public Effect<Done> unmarkSlotAvailable(Command.UnmarkSlotAvailable cmd) {
        Participant p = cmd.participant();

        if (p == null || p.id() == null || p.id().isBlank() || p.participantType() == null) {
            return effects().error("invalid participant");
        }

        if (!currentState().isWaiting(p.id(), p.participantType())) {
            return effects().reply(Done.done());
        }

        BookingEvent event =
            new BookingEvent.ParticipantUnmarkedAvailable(entityId, p.id(), p.participantType());

        return effects()
            .persist(event)
            .thenReply(__ -> Done.done());
    }

    // NOTE: booking a slot should produce 3
    // `ParticipantBooked` events
    public Effect<Done> bookSlot(Command.BookReservation cmd) {
        if (cmd.bookingId() == null || cmd.bookingId().isBlank()) {
            return effects().error("bookingId is required");
        }

        if (!isFutureSlot(entityId)) {
            return effects().error("bookings can only be created for future slots");
        }

        if (!currentState().findBooking(cmd.bookingId()).isEmpty()) {
            return effects().error("booking already exists");
        }

        if (!currentState().isBookable(cmd.studentId(), cmd.aircraftId(), cmd.instructorId())) {
            return effects().error("slot is not bookable; student, aircraft, and instructor must all be available");
        }

        List<BookingEvent> events =
            List.of(
                new BookingEvent.ParticipantBooked(
                    entityId, cmd.studentId(), ParticipantType.STUDENT, cmd.bookingId()),
                new BookingEvent.ParticipantBooked(
                    entityId, cmd.aircraftId(), ParticipantType.AIRCRAFT, cmd.bookingId()),
                new BookingEvent.ParticipantBooked(
                    entityId, cmd.instructorId(), ParticipantType.INSTRUCTOR, cmd.bookingId()));

        return effects()
            .persistAll(events)
            .thenReply(__ -> Done.done());
    }

    // NOTE: canceling a booking should produce 3
    // `ParticipantCanceled` events
    public Effect<Done> cancelBooking(String bookingId) {
        if (bookingId == null || bookingId.isBlank()) {
            return effects().error("bookingId is required");
        }

        List<Booking> bookings = currentState().findBooking(bookingId);

        if (bookings.isEmpty()) {
            return effects().error("booking not found");
        }

        List<BookingEvent> events =
            bookings.stream()
                .map(
                    b ->
                        new BookingEvent.ParticipantCanceled(
                            entityId,
                            b.participant().id(),
                            b.participant().participantType(),
                            bookingId))
                .map(BookingEvent.class::cast)
                .toList();

        return effects()
            .persistAll(events)
            .thenReply(__ -> Done.done());
    }

    public ReadOnlyEffect<Timeslot> getSlot() {
        return effects().reply(currentState());
    }

    @Override
    public Timeslot emptyState() {
        return new Timeslot(
                // NOTE: these are just estimates for capacity based on it being a sample
                HashSet.newHashSet(10), HashSet.newHashSet(10));
    }

    @Override
    public Timeslot applyEvent(BookingEvent event) {
        return switch (event) {
            case BookingEvent.ParticipantMarkedAvailable e -> currentState().reserve(e);
            case BookingEvent.ParticipantUnmarkedAvailable e -> currentState().unreserve(e);
            case BookingEvent.ParticipantBooked e -> currentState().book(e);
            case BookingEvent.ParticipantCanceled e -> currentState().cancelBooking(e.bookingId());
        };
    }

    private boolean isFutureSlot(String slotId) {
        try {
            LocalDateTime slotTime =
                LocalDateTime.parse(slotId, DateTimeFormatter.ofPattern("yyyy-MM-dd-HH"));
            return slotTime.isAfter(LocalDateTime.now());
        } catch (Exception e) {
            return false;
        }
    }

    public sealed interface Command {
        record MarkSlotAvailable(Participant participant) implements Command {
        }

        record UnmarkSlotAvailable(Participant participant) implements Command {
        }

        record BookReservation(
                String studentId, String aircraftId, String instructorId, String bookingId)
                implements Command {
        }
    }
}
