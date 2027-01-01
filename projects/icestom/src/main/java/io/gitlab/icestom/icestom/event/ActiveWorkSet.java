package io.gitlab.icestom.icestom.event;

import io.gitlab.icestom.icestom.event.stage.EventStage;
import net.minestom.server.entity.Player;

import java.util.*;

public class ActiveWorkSet implements EventStage.WorkSetView {
    private final List<EventParticipant> participants;
    private final List<EventSpectator> spectators;
    private final Map<String, Object> props;

    private final Map<UUID, EventParticipant> weakParticipantMap = new HashMap<>();

    private final Map<Player, EventParticipant> weakActiveParticipants = new HashMap<>();
    private final Map<UUID, EventParticipant> weakParticipants = new HashMap<>();

    private final Map<EventParticipant, Player> weakPreviousActiveParticipant = new HashMap<>();

    public ActiveWorkSet() {
        this(List.of(), List.of(), Map.of());
    }

    public ActiveWorkSet(EventStage.WorkSet workSet) {
        this(workSet.participants(), workSet.spectators(), workSet.props());
    }

    private ActiveWorkSet(List<EventParticipant> participants, List<EventSpectator> spectators, Map<String, Object> props) {
        this.participants = new ArrayList<>(participants);
        this.spectators = new ArrayList<>(spectators);
        this.props = new HashMap<>(props);

        populateCache();
    }

    private void populateCache() {
        for (EventParticipant participant : participants) {
            weakParticipantMap.put(participant.getUuid(), participant);
            participant.getPlayers().forEach(player -> weakParticipants.put(player, participant));
        }
    }

    public void addFrom(EventStage.WorkSet workSet) {
        workSet.participants().forEach(this::addParticipant);
        workSet.spectators().forEach(this::addSpectator);
        workSet.props().forEach(this::setProp);
    }

    public void setProp(String key, Object value) {
        props.put(key, value);
    }

    public void unsetProp(String key) {
        props.remove(key);
    }

    public void addSpectator(EventSpectator spectator) {
        spectators.add(spectator);
    }

    public void addParticipant(EventParticipant participant) {
        for (UUID participantPlayer : participant.getPlayers()) {
            if (weakParticipants.containsKey(participantPlayer)) {
                throw new UnsupportedOperationException("Participant has a player that is already participating!");
            }
        }

        participants.add(participant);
        weakParticipantMap.put(participant.getUuid(), participant);

        populateCache();

        weakActiveParticipants.put(participant.getCurrentPlayer(), participant);
        weakPreviousActiveParticipant.put(participant, participant.getCurrentPlayer());
    }

    public void removeParticipant(EventParticipant participant) {
        participants.remove(participant);
        weakParticipantMap.remove(participant.getUuid());

        participant.getPlayers().forEach(weakParticipants::remove);

        weakActiveParticipants.remove(participant.getCurrentPlayer());
        weakPreviousActiveParticipant.remove(participant);
    }

    public void updateActiveParticipant(EventParticipant eventParticipant) {
        if (!participants.contains(eventParticipant)) {
            throw new UnsupportedOperationException("Can't update a participant that isn't participating!");
        }

        Player old = weakPreviousActiveParticipant.get(eventParticipant);

        weakActiveParticipants.remove(old);
        weakActiveParticipants.put(eventParticipant.getCurrentPlayer(), eventParticipant);
        weakPreviousActiveParticipant.put(eventParticipant, eventParticipant.getCurrentPlayer());
    }

    public List<Player> getActivelyParticipatingPlayers() {
        return List.copyOf(weakActiveParticipants.keySet());
    }

    public EventParticipant getParticipantFromId(UUID uuid) {
        return weakParticipantMap.get(uuid);
    }

    public boolean isPlayerParticipating(UUID player) {
        return weakParticipants.containsKey(player);
    }

    public boolean isPlayerActivelyParticipating(Player player) {
        return weakActiveParticipants.containsKey(player);
    }

    public EventParticipant getParticipantFromActivePlayer(Player player) {
        return weakActiveParticipants.get(player);
    }

    public EventParticipant getParticipantFromPlayer(UUID player) {
        return weakParticipants.get(player);
    }

    public int getIndexOfParticipant(EventParticipant participant) {
        return participants.indexOf(participant);
    }

    public List<EventParticipant> participants() {
        return participants;
    }

    public List<EventSpectator> spectators() {
        return spectators;
    }

    public Map<String, Object> props() {
        return props;
    }
}