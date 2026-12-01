from app.llm import describe_llm_failure, test_llm_connection

if __name__ == "__main__":
    try:
        print("Testing OpenRouter connection...")
        result = test_llm_connection()
        print("\nModel response:")
        print(result)
    except Exception as error:
        print("\nConnection failed.")
        print(describe_llm_failure(error))
