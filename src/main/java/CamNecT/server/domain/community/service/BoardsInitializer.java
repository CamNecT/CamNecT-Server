package CamNecT.server.domain.community.service;

import CamNecT.server.domain.community.model.Boards;
import CamNecT.server.domain.community.model.enums.BoardCode;
import CamNecT.server.domain.community.repository.BoardsRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class BoardsInitializer implements ApplicationRunner {

    private final BoardsRepository boardsRepository;

    @Override
    public void run(ApplicationArguments args) {
        ensure(BoardCode.INFO, "정보");
        ensure(BoardCode.QUESTION, "질문");
    }

    private void ensure(BoardCode code, String name) {
        if (boardsRepository.existsByCode(code)) return;

        try {
            boardsRepository.saveAndFlush(Boards.of(code, name));
        } catch (DataIntegrityViolationException e) {
            if (!boardsRepository.existsByCode(code)) throw e;
        }
    }
}
