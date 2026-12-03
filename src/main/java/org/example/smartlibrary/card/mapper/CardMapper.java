package org.example.smartlibrary.card.mapper;

import org.example.smartlibrary.card.dto.CardOperationResponse;
import org.example.smartlibrary.card.dto.CardResponse;
import org.example.smartlibrary.card.entity.Card;
import org.example.smartlibrary.card.entity.CardOperation;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(componentModel = "spring")
public interface CardMapper {

    @Mapping(target = "synced", expression = "java(toSyncedState(card))")
    CardResponse toResponse(Card card);

    CardOperationResponse toResponse(CardOperation operation);

    default CardResponse.SyncedChipState toSyncedState(Card card) {
        return new CardResponse.SyncedChipState(card.getAppletState(), card.getPinTriesLeft(), card.getPukTriesLeft(),
                card.getLastCounter(), card.getLastBalanceVnd(), card.getLastDebtVnd(), card.getLastSyncedAt());
    }
}
