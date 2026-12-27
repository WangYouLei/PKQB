package pkqb.service.strategy.impl;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import pkqb.enums.RubricQuestionTypeEnum;
import pkqb.service.strategy.QuestionExtractStrategy;

import java.util.regex.Matcher;

@Component
@Order(1)
public class TrueFalseQuestionStrategy implements QuestionExtractStrategy {
    
    @Override
    public boolean canHandle(String questionText, Matcher questionMatcher) {
        if (questionText == null) return false;
        return questionText.endsWith("√") || questionText.endsWith("×")
                || questionText.endsWith("对") || questionText.endsWith("错")
                || questionText.endsWith("正确") || questionText.endsWith("错误");
    }

    @Override
    public QuestionExtractResult extract(String questionText, Matcher questionMatcher) {
        if (questionText == null) {
            return null;
        }
        
        QuestionExtractResult result = new QuestionExtractResult();
        String answer = "错误";
        
        if (questionText.endsWith("√") || questionText.endsWith("对") || questionText.endsWith("正确")) {
            answer = "正确";
        }
        
        String cleanedQuestion = questionText.replaceAll("(?:正确|错误|[√×对错\\s])+$", "").trim();
        result.setQuestion(cleanedQuestion);
        result.setAnswer(answer);
        result.setQuestionType(getQuestionType());
        
        return result;
    }
    
    @Override
    public String getQuestionType() {
        return RubricQuestionTypeEnum.TRUE_FALSE.getCode();
    }
}
